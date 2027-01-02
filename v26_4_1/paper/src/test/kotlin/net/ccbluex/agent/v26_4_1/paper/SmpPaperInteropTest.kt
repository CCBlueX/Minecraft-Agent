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
import net.ccbluex.agent.skills.games.smp.BasesSnapshot
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.FarmSource
import net.ccbluex.agent.skills.games.smp.FarmYield
import net.ccbluex.agent.skills.games.smp.MarketSnapshot
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.ServerEvent
import net.ccbluex.agent.skills.games.smp.ShulkerEntry
import net.ccbluex.agent.skills.games.smp.ShulkerKind
import net.ccbluex.agent.skills.games.smp.ShulkerLocation
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.StatusKind
import net.ccbluex.agent.skills.games.smp.StatusRules
import net.ccbluex.agent.skills.games.smp.TeleportCommands
import net.ccbluex.agent.skills.games.smp.randomTeleport
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.OwnAuction
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.function.BiConsumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Snapshots, commands and the lines of a server on Paper.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpPaperInteropTest {

    @Test
    fun `a snapshot with bases in two dimensions reads back the same`(@TempDir dir: File) {
        val overworld = StashState(
            home = BlockPos(300, 12, 300),
            chest = BlockPos(301, 12, 300),
            isSealed = true,
            stashedItems = 42,
            sealPos = BlockPos(300, 14, 300),
            dimensionId = Level.OVERWORLD,
        )
        val nether = StashState(
            home = BlockPos(40, 64, 40),
            chest = BlockPos(41, 64, 40),
            isSealed = true,
            stashedItems = 16,
            sealPos = BlockPos(40, 66, 40),
            dimensionId = Level.NETHER,
        )
        val original = snapshotOf(overworld, nether)
        val failures = ArrayList<Exception>()
        val file = SnapshotFile(
            SmpSnapshot::class.java,
            File(dir, "paper-smp-snapshot.json"),
            BiConsumer { _, failure -> failures += failure },
        )
        file.save(original)
        file.flush()
        assertTrue(failures.isEmpty(), "saved: $failures")
        assertTrue(file.file.isFile)
        assertNull(dir.listFiles()?.firstOrNull { it.name.endsWith(".tmp") }, "left a .tmp file behind")

        val read = assertNotNull(file.load().join())
        assertEquals(original, read)
        assertEquals(overworld, read.bases.stashes[Level.OVERWORLD])
        assertEquals(nether, read.bases.stashes[Level.NETHER])

        file.file.writeText("{not-json")
        assertNull(file.load().join())
    }

    private fun snapshotOf(overworld: StashState, nether: StashState): SmpSnapshot = SmpSnapshot(
        bases = BasesSnapshot(
            stashes = mapOf(Level.OVERWORLD to overworld, Level.NETHER to nether),
            serverHome = overworld.home,
            landing = BlockPos(280, 70, 280),
            isBuilt = true,
            compromised = setOf(BlockPos(10, 10, 10)),
        ),
        auctions = AuctionBook.Snapshot(
            auctions = listOf(OwnAuction(3, Items.DIAMOND, 4, 1_500.0, 100L)),
            owed = mapOf("ord-1" to 128),
            profit = 4_200.0,
            sales = 3,
            nextId = 4,
        ),
        market = MarketSnapshot(
            fairValues = mapOf(
                Items.DIAMOND.id to FairValueTracker.History(
                    samples = listOf(FairValueTracker.Sample("ah-1", 400.0, "SellerA", 80L)),
                    ewma = 395.0,
                    ewmaTick = 80L,
                ),
            ),
            balance = 9_500.0,
            multipliers = mapOf("crops" to 2.0),
        ),
        farmYields = mapOf(FarmSource.SPAWNER to FarmYield(1_200.0, 200L)),
        shulkers = listOf(ShulkerEntry("goods-1", ShulkerKind.COMMODITY, ShulkerLocation.ENDER_CHEST, itemCount = 9)),
        ticks = 500L,
    )

    @Test
    fun `a bot in the nether knows its menu for random teleports and reads the server's lines`(@TempDir dir: File) {
        val netherWild = listOf(MenuButton.ByName("Nether Wild"))
        val rules = StatusRules()
            .with(StatusKind.BALANCE, """balance:\s*(?<value>.+)""")
            .with(StatusKind.MULTIPLIER, """(?<category>\w+) multiplier:\s*(?<value>.+)""")
            .with(StatusKind.COMBAT_TAG, """combat timer:\s*(?<value>.+)""")
        val config = SmpConfig()
            .withCommands(
                Commands(
                    teleport = TeleportCommands(
                        randomTeleport = "/rtp",
                        randomTeleportMenu = listOf(MenuButton.ByName("Overworld")),
                        dimensionRandomTeleport = mapOf(Level.NETHER to netherWild),
                    ),
                ),
            )
            .withParty(PartyOptions(trustedTeammates = setOf("PaperAlly")))
            .withRules(rules)
        val server = StubServer(StubLevel(Level.NETHER))
        val bot = server.spawn("PaperBot")
        val smp = SmpHost(dir, config).attach(bot)
        assertEquals("SMP", smp.name)

        val early = smp.onScoreboard(listOf("§eBalance: §a$15.5K", "§bCrops Multiplier: §a2.5x"))
        assertEquals(listOf(ServerEvent.BalanceUpdated(15_500.0), ServerEvent.MultiplierUpdated("crops", 2.5)), early)
        val session = assertNotNull(server.begin(bot).session)
        assertEquals(15_500.0, smp.snapshot()?.market?.balance, "what came before the session counts")
        assertEquals(listOf(ServerEvent.CombatTagUpdated(100)), smp.onActionBar("§cCombat Timer: 5s"))
        assertEquals(100, session.senses.combatTagTicks)

        val teleport = assertNotNull(session.randomTeleport(Level.NETHER))
        assertEquals("/rtp", teleport.command)
        assertEquals(netherWild, teleport.menu)
    }
}
