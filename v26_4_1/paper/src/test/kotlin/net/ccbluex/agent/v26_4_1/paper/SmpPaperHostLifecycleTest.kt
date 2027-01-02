/*
 * This file is part of Minecraft Agent (https://github.com/CCBlueX/Minecraft-Agent)
 *
 * Copyright (c) 2026 CCBlueX
 *
 * Minecraft Agent is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Minecraft Agent is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Minecraft Agent. If not, see <https://www.gnu.org/licenses/>.
 */

package net.ccbluex.agent.v26_4_1.paper

import net.ccbluex.agent.bukkit.SmpHost
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.FarmRanker
import net.ccbluex.agent.skills.games.smp.FarmSource
import net.ccbluex.agent.skills.games.smp.FarmYield
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.OwnAuction
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.stations.Anvil
import net.ccbluex.agent.skills.stations.Brewing
import net.ccbluex.agent.skills.stations.VillagerTrading
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.function.Consumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * What [SmpHost] keeps of its bots on Paper when they despawn, respawn and when the server crashes.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpPaperHostLifecycleTest {
    private val options = Options(restock = RestockOptions.NONE)

    @Test
    fun `a session survives despawn, respawn and a restart with a broken file`(@TempDir dir: File) {
        val ledger = PartyMarketLedger()
        val config = SmpConfig(options)
            .withCommands(Commands(utility = UtilityCommands(enderChest = "/ec")))
            .withParty(PartyOptions(Role.TRADER, trustedTeammates = setOf("PaperHostFarmer")))
            .withLedger(ledger)
        val chest = BlockPos(201, 12, 200)
        val stash = StashState(BlockPos(200, 12, 200), chest, isSealed = true, stashedItems = 14)
        val auction = OwnAuction(1, Items.DIAMOND, 4, 1_600.0, 120L)

        val server = StubServer()
        val host = SmpHost(dir, config).bind(server.bots)
        val bot = server.spawn("PaperHostTrader")
        host.attach(bot, config.withStash(stash))
        val smp = server.begin(bot)
        assertTrue(ledger.isMember("PaperHostTrader"))
        smp.restore(assertNotNull(smp.snapshot()).copy(auctions = AuctionBook.Snapshot(listOf(auction)), ticks = 120L))

        server.bots.respawn(bot)
        server.flush()
        val respawned = server.begin(bot)
        assertNotSame(smp, respawned)
        assertEquals(listOf(auction), respawned.snapshot()?.auctions?.auctions)
        assertEquals(chest, respawned.session?.stash?.chest)
        host.close()

        val file = host.fileFor("PaperHostTrader")
        assertTrue(File(dir, "${file.name}.bak").isFile, "the save before the last is the backup")
        file.writeText("{corrupt-restart")

        val restarted = SmpHost(dir, config)
        val restartedServer = StubServer()
        val restartedBot = restartedServer.spawn("PaperHostTrader")
        restarted.attach(restartedBot)
        val restored = restartedServer.begin(restartedBot)
        assertEquals(listOf(auction), restored.session?.auctions?.auctions)
        assertEquals(chest, restored.session?.stash?.chest)
        assertEquals(Role.TRADER, restored.config.party.role)

        restarted.close()
        File(dir, "${file.name}.bak").delete()
        assertNotNull(SnapshotFile(SmpSnapshot::class.java, file).load().join(), "the next save repaired the file")
    }

    @Test
    fun `the spawner becomes the best farm when mob drops sell for more`() {
        val economy = object : Economy {
            override val balance: Double = 2_000.0
            override val sellQuotes: List<SellQuote> = listOf(
                SellQuote(Items.BAMBOO, 8.0, "crops"),
                SellQuote(Item.of("bone"), 95.0, "mobs"),
            )
            override fun sellMultiplier(category: String): Double = if (category == "mobs") 2.0 else 1.0
        }
        assertEquals(FarmSource.SPAWNER, FarmRanker().best(listOf(FarmSource.CROPS, FarmSource.SPAWNER), economy))

        val ledger = PartyMarketLedger()
        ledger.report("BotA", 2_000.0, emptyMap())
        val budget = ExposureLimits(0.35, 0.75, 0.15)
            .budgetFor(Items.DIAMOND, ledger.cash, 200.0, ledger.committed(nowTicks = 0L))
        assertEquals(700.0, budget, 1e-6)
    }

    @Test
    fun `three bots and their ledger come back after a crash that broke two files`(@TempDir dir: File) {
        val roles = mapOf(
            "StressFarmer" to Role.FARMER,
            "StressTrader" to Role.TRADER,
            "StressWatcher" to Role.WATCHER,
        )
        val fairValues = runTeam(dir, roles)
        val ledgerFile = File(dir, "party-market-ledger.json")
        assertTrue(File(dir, "${ledgerFile.name}.bak").isFile)
        ledgerFile.writeText("{corrupt-crash")
        File(dir, "StressTrader-smp.json").writeText("{corrupt-trader")

        val ledger = PartyMarketLedger()
        val config = SmpConfig(options).withLedger(ledger)
        val host = SmpHost(dir, config)
        assertTrue(ledger.isMember("StressTrader"))
        assertEquals(fairValues, ledger.fairValue.snapshot())
        assertEquals(400.0, assertNotNull(ledger.fairValue.estimate(Items.DIAMOND)).median, 0.01)
        val server = StubServer()
        for ((name, role) in roles) {
            val bot = server.spawn(name)
            host.attach(bot, config.withRole(role))
            assertEquals(FarmYield(2_400.0, 200L), server.begin(bot).snapshot()?.farmYields?.get(FarmSource.SPAWNER))
        }
        host.close()
        File(dir, "${ledgerFile.name}.bak").delete()
        val repaired = SnapshotFile(PartyMarketLedger.Snapshot::class.java, ledgerFile).load().join()
        assertEquals(roles.keys, assertNotNull(repaired).members)
    }

    @Test
    fun `a config of its own gives a bot another party, stash and stations than the host has`(@TempDir dir: File) {
        val economy = EconomyOptions(fairValue = FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val hostConfig = SmpConfig(options.copy(economy = economy))
            .withParty(PartyOptions(Role.FARMER, trustedTeammates = setOf("PaperMate")))
            .withStations(Brewing(minPerTarget = 2), VillagerTrading(maxTradesPerPass = 12), Anvil(maxLevelCost = 25))
        val own = hostConfig
            .withParty(PartyOptions(Role.TRADER, trustedTeammates = setOf("PaperAlly")))
            .withStash(StashState(BlockPos(90, 64, 90), BlockPos(91, 64, 90), isSealed = true))
            .withStations(Brewing(minPerTarget = 3), VillagerTrading(maxEmeraldCost = 20), Anvil(maxLevelCost = 28))
        assertEquals(hostConfig.tasks.map { it.name }, own.tasks.map { it.name }, "each station is there once")

        val server = StubServer()
        val host = SmpHost(dir, hostConfig).bind(server.bots)
        val bot = server.spawn("FullStackPaperBot")
        host.attach(bot, own, Consumer {})
        val smp = server.begin(bot)
        assertEquals(Role.TRADER, smp.config.party.role)
        assertEquals(setOf("PaperAlly"), smp.config.party.trustedTeammates)
        assertEquals(BlockPos(91, 64, 90), smp.snapshot()?.bases?.stashes?.get(Level.OVERWORLD)?.chest)
        assertTrue(smp.config.tasks.map { it.name }.containsAll(listOf("Brewing", "VillagerTrading", "Anvil")))
        host.saveAll()
        host.close()
        assertTrue(host.fileFor("FullStackPaperBot").isFile)
    }

    private fun runTeam(dir: File, roles: Map<String, Role>): Map<String, FairValueTracker.History> {
        val ledger = PartyMarketLedger()
        val config = SmpConfig(options).withLedger(ledger)
            .withStash(StashState(BlockPos(100, 64, 100), BlockPos(101, 64, 100), isSealed = true))
        val samples = listOf("a" to 400.0, "b" to 410.0, "c" to 390.0).mapIndexed { index, (id, price) ->
            FairValueTracker.Sample(id, price, "Seller$index", 10L * index)
        }
        val history = FairValueTracker.History(samples, ewma = 400.0, ewmaTick = 30L)
        ledger.restore(PartyMarketLedger.Snapshot(fairValues = mapOf(Items.DIAMOND.id to history)))
        val server = StubServer()
        val host = SmpHost(dir, config).bind(server.bots)
        for ((name, role) in roles) {
            val bot = server.spawn(name)
            host.attach(bot, config.withRole(role))
            val smp = server.begin(bot)
            val yields = mapOf(FarmSource.SPAWNER to FarmYield(2_400.0, 200L))
            smp.restore(assertNotNull(smp.snapshot()).copy(farmYields = yields, ticks = 100L))
        }
        repeat(2) {
            host.saveAll()
            server.flush()
        }
        host.close()
        return ledger.fairValue.snapshot()
    }
}
