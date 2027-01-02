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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.itemId
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.stations.Anvil
import net.ccbluex.agent.skills.stations.NETHERITE_INGOT
import net.ccbluex.agent.skills.stations.NETHERITE_UPGRADE_TEMPLATE
import net.ccbluex.agent.skills.stations.Smithing
import net.ccbluex.agent.skills.stations.VillagerTrades
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.alchemy.Potions
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpTeamSoakTest {

    @Test
    fun `three bots trade, get attacked, trapped and restarted without losing what they own`(@TempDir dir: File) {
        val team = SoakTeam(dir)
        val startingEquity = team.equity()

        team.play(300)
        val upgrading = team.farmerSmp
        assertTrue(upgrading.done("VillagerTrades") >= 2, "traded with villagers")
        assertTrue(upgrading.done("Anvil") >= 1, "merged the books")
        assertTrue(upgrading.done("Smithing") >= 1, "upgraded the sword")
        assertTrue(upgrading.done("PackingKitShulker") >= 1, "packed the spare kit")
        assertEquals(5, team.sharpness(), "has the merged enchantment")

        team.crashDiamondsAndRaiseDrops()
        team.play(200)
        assertTrue(team.farmerSmp.done("UnpackingShulker") >= 1, "sold the goods while they were dear")

        val raider = team.watcher.level.playerNamed("ChaosRaider", Vec3(303.0, 10.0, 300.5))
        team.watcher.opponents += "ChaosRaider"
        team.watcher.triggerPvpHit(raider, damage = 5f)
        team.play(140)
        raider.discard()

        team.trapFarmerAtPortal()
        team.play(180)
        assertTrue(team.farmerSmp.count(Stat.PORTAL_TRAPS_ESCAPED) >= 1, "got out of the trapped portal")

        val catalog = team.farmerSmp.running.shulkers.snapshot()
        assertTrue(catalog.isNotEmpty())
        team.restartFromBackups()
        team.play(1)
        assertEquals(catalog, team.farmerSmp.running.shulkers.snapshot(), "still knows its shulker boxes")
        team.play(179)

        assertEquals(2, team.farmer.shulkerBoxes, "lost no shulker box")
        assertEquals(0, team.collisions, "never bid for the same listing or an own one")
        assertEquals(0, team.servers.sumOf { it.combatTagViolations }, "sent no command while tagged")
        val sword = team.farmer.carried.single { it.itemId == "netherite_sword" }
        assertTrue(sword.getEnchantmentLevel(Enchantment.of("sharpness")) >= 5)
        val gain = team.equity() - startingEquity
        assertTrue(gain > 2_000.0, "gained $gain")
        assertTrue(team.ledger.fairValue.trackedItems <= 32)
    }
}

/**
 * A farmer, a trader and a watcher on worlds of their own who share a market, its [ledger] and the files in [dir].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private class SoakTeam(private val dir: File) {
    val farmer = member("SoakFarmer", 1_500.0).apply(::equipFarmer)
    private val trader = member("SoakTrader", 2_500.0)
    val watcher = member("SoakWatcher", 2_000.0).apply(::equipWatcher)
    val servers = listOf(farmer, trader, watcher)
    private val buyers = listOf(trader, watcher)
    private val bought = HashSet<String>()

    var ledger = PartyMarketLedger()
        private set
    var collisions = 0
        private set

    val farmerSmp: Smp get() = farmer.agent.game as Smp

    init {
        ledger.fairValue.observe(OFFERS, nowTicks = 1L)
        ledger.fairValue.recordSale(Items.DIAMOND, nowTicks = 1L)
        ledger.fairValue.recordSale(Items.EMERALD, nowTicks = 1L)
        for (server in buyers) {
            server.listings += OFFERS
            server.market.instantAuctionSell = false
            server.market.ownAuctionBuyDelayTicks = 8
        }
        servers.forEach(::start)
    }

    fun play(ticks: Int) = repeat(ticks) {
        val offered = buyers.map { it.listingIds() }
        servers.forEach { it.tick() }
        val gone = buyers.zip(offered).flatMap { (server, before) -> before - server.listingIds() }
        collisions += gone.count { !bought.add(it) } + gone.count { it == OWN_LISTING }
        for (server in buyers) server.listings.removeAll { it.id in bought }
    }

    fun equity(): Double =
        servers.sumOf { it.balance } + buyers.sumOf { server -> server.market.ownAuctions.sumOf { it.price } }

    /**
     * The best level of sharpness the farmer has, on a sword or in a book.
     */
    fun sharpness(): Int {
        val sharpness = Enchantment.of("sharpness")
        return farmer.carried.maxOf { maxOf(it.getEnchantmentLevel(sharpness), it.storedEnchantments[sharpness] ?: 0) }
    }

    fun crashDiamondsAndRaiseDrops() {
        farmer.multipliers["mobs"] = 2.5
        farmer.buyOrders += BuyOrder("bones", BONE, unitPrice = 90.0, remaining = 64, buyer = "SurgeBuyer")
        val crash = listOf(
            auction("crash-a", Items.DIAMOND, 1, 280.0, "DumpA"),
            auction("crash-b", Items.DIAMOND, 1, 270.0, "DumpB"),
            auction("crash-c", Items.DIAMOND, 1, 290.0, "DumpC"),
            auction("crash-cheap", Items.DIAMOND, 4, 480.0, "PanicSeller"),
        )
        buyers.forEach { it.listings += crash }
        ledger.fairValue.observe(crash, trader.ticksElapsed.toLong())
    }

    fun trapFarmerAtPortal() {
        farmer.dimensionId = Level.NETHER
        val pos = BlockPos(310, 10, 310)
        farmer.place(McBlocks.NETHER_PORTAL, pos.south(), pos.south().above())
        for (x in -1..1) for (z in -1..2) for (y in 0..2) {
            val isInside = x == 0 && z in 0..1
            if (isInside && y < 2) continue
            val wall = pos.offset(x, y, z)
            farmer.place(McBlocks.OBSIDIAN, wall)
            farmer.protectedRegion += wall
        }
        farmer.mcPlayer.snapTo(310.5, 10.0, 310.5, 0f, 0f)
        farmer.mcPlayer.setOnGround(true)
        assertNotNull(farmerSmp.running.defense.portals.find(), "the trap is set")
    }

    /**
     * Stops every bot, cuts off all their files and starts new ones from the backups.
     */
    fun restartFromBackups() {
        for (server in servers) {
            val smp = server.agent.game as Smp
            smp.save()
            fileOf(server).flush()
            smp.stop(server.agent)
            fileOf(server).flush()
        }
        repeat(2) {
            ledgerFile(ledgerPath).save(ledger.snapshot())
            ledgerFile(ledgerPath).flush()
        }
        for (path in servers.map(::pathOf) + ledgerPath) path.writeText("{cut off")

        ledger = PartyMarketLedger()
        ledger.restore(assertNotNull(ledgerFile(ledgerPath).load().join()))
        assertTrue(servers.all { ledger.isMember(it.playerName) })
        servers.forEach(::start)
    }

    private val ledgerPath get() = File(dir, "ledger.json")

    private fun pathOf(server: MockSmpServer) = File(dir, "${server.playerName}.json")

    private fun fileOf(server: MockSmpServer) = snapshotFile(pathOf(server))

    private fun MockSmpServer.listingIds() = listings.map { it.id }.filterNot { it.startsWith("own-") }.toSet()

    private fun member(name: String, balance: Double): MockSmpServer {
        val world = TestWorld()
            .fill(285, 4, 285, 315, 9, 315, McBlocks.STONE.defaultBlockState())
            .fill(295, 10, 295, 305, 13, 305, McBlocks.AIR.defaultBlockState())
        val env = SharedWorldEnv(world, TestLevel(world), HashMap(), name)
        val server = MockSmpServer(startingBalance = balance, warmupDurationTicks = 10, sharedEnv = env).livingAt(HOME)
        server.mcPlayer.setOnGround(true)
        return server
    }

    private fun start(server: MockSmpServer) {
        val role = when (server) {
            farmer -> Role.FARMER
            trader -> Role.TRADER
            else -> Role.WATCHER
        }
        val options = quickOptions(minStash = 100).copy(
            teleport = TeleportOptions(warmupTicks = 10, settleTicks = 6),
            kit = if (role == Role.FARMER) FARMER_KIT else null,
            saveIntervalTicks = 160,
        )
        server.agent.game = smpOf(
            senses = server.senses,
            options = options,
            stash = StashState(HOME),
            party = PartyOptions(role, servers.map { it.playerName }.toSet() - server.playerName),
            ledger = ledger,
            stations = if (role == Role.FARMER) farmerStations() else emptyList(),
            file = fileOf(server),
        )
    }

    private fun farmerStations() = listOf(
        VillagerTrades(maxTradesPerPass = 8, restockBackoffTicks = 1_200),
        Anvil(maxLevelCost = 25),
        Smithing(),
    )

    private fun equipWatcher(server: MockSmpServer) {
        server.wear(Items.DIAMOND_CHESTPLATE)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.ENDER_PEARL, 2)
    }

    private fun equipFarmer(server: MockSmpServer) {
        server.place(McBlocks.ANVIL, BlockPos(301, 10, 300))
        server.place(McBlocks.SMITHING_TABLE, BlockPos(301, 10, 301))
        server.mcPlayer.experienceLevel = 30
        server.wear(Item.of("netherite_helmet"), Item.of("netherite_leggings"), Item.of("netherite_boots"))
        server.wear(Items.DIAMOND_CHESTPLATE)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(NETHERITE_UPGRADE_TEMPLATE, 2)
        server.giveItem(NETHERITE_INGOT, 2)
        server.giveItem(Items.DIAMOND_PICKAXE, 1)
        repeat(2) { server.giveItem(Items.STICK, 64) }
        server.giveItem(Item.of("book"), 2)
        server.giveItem(Items.TOTEM_OF_UNDYING, 2)
        server.giveItem(Items.GOLDEN_APPLE, 10)
        server.giveItem(Items.ENDER_PEARL, 4)
        server.giveItem(Items.FIREWORK_ROCKET, 12)
        server.mcPlayer.inventory.add(MockSmpItems.potion(Potions.FIRE_RESISTANCE, splash = true))
        server.mcPlayer.inventory.add(MockSmpItems.potion(Potions.STRENGTH, splash = true))
        server.giveItem(Item.of("shulker_box"), 1)
        server.mcPlayer.inventory.add(MockSmpItems.filledShulker(listOf(mcStack(BONE, 64))))
        server.sellQuotes += SellQuote(BONE, 25.0, "mobs")
        server.multipliers["mobs"] = 1.0
        settleVillagers(server)
    }

    private fun settleVillagers(server: MockSmpServer) {
        val book = MockSmpVillagers.enchantedBook(server.level, McEnchantments.SHARPNESS to 4)
        server.villagers.spawnVillager(
            Vec3(302.5, 10.0, 300.5),
            listOf(MockOffer(mcStack(Items.STICK, 32), result = mcStack(Items.EMERALD, 8), maxUses = 1, uses = 1)),
        )
        server.villagers.spawnVillager(
            Vec3(300.5, 10.0, 302.5),
            listOf(
                MockOffer(mcStack(Items.STICK, 16), result = mcStack(Items.EMERALD, 16), maxUses = 4),
                MockOffer(mcStack(Items.EMERALD, 8), mcStack(Item.of("book")), book, maxUses = 2),
            ),
        )
    }

    private companion object {
        const val OWN_LISTING = "diamond-own"

        val BONE = Item.of("bone")
        val FARMER_KIT =
            EMPTY_KIT.copy(minTotems = 1, minGoldenApples = 4, minEnderPearls = 2, minFireworkRockets = 4)
        val OFFERS = listOf(
            auction("diamond-a", Items.DIAMOND, 1, 600.0, "MarketA"),
            auction("diamond-b", Items.DIAMOND, 1, 610.0, "MarketB"),
            auction("diamond-c", Items.DIAMOND, 1, 590.0, "MarketC"),
            auction("diamond-bait", Items.DIAMOND, 1, 9_500.0, "Spoofer"),
            auction(OWN_LISTING, Items.DIAMOND, 2, 500.0, "SoakTrader"),
            auction("diamond-cheap-a", Items.DIAMOND, 2, 520.0, "BargainA"),
            auction("diamond-cheap-b", Items.DIAMOND, 2, 540.0, "BargainB"),
            auction("emerald-a", Items.EMERALD, 1, 500.0, "MarketA"),
            auction("emerald-b", Items.EMERALD, 1, 510.0, "MarketB"),
            auction("emerald-c", Items.EMERALD, 1, 490.0, "MarketC"),
            auction("emerald-cheap", Items.EMERALD, 2, 420.0, "BargainC"),
        )
    }
}
