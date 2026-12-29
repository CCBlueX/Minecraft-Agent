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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.PartyMarketLedgerStore
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.v26_3.toMinecraft
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Long-horizon 3-bot (`FARMER` + `TRADER` + `WATCHER`) SMP chaos soak benchmark exercising the full R1-R10 stack
 * simultaneously across: villager hall + anvil upgrades, shared-ledger auction sniping under market crash & spoof
 * injection, surge shulker liquidation, combat-tagged raid ambush, trapped Nether portal escape, and mid-run primary
 * JSON corruption with `.bak` crash recovery.
 *
 * @agent gemini-4-neon
 */
class SmpSoakTest {

    @Test
    fun `3-bot chaos soak preserves shulkers, zero self-bids, zero combat violations and positive equity`(
        @TempDir dir: File,
    ) {
        val rig = buildSoakRig(dir)
        val initialEquity = rig.totalTeamEquity()
        val boughtIds = HashSet<String>()
        var duplicateOrSelfBids = 0

        // Phase 1 (ticks 1..160): Villager hall + anvil gear upgrade + shared-ledger sniping & spoof rejection
        repeat(160) {
            duplicateOrSelfBids += rig.stepAll(boughtIds)
        }
        assertTrue(rig.farmerSmp.renewalMetrics.villagerTrades >= 2, "farmer traded at villager hall")
        assertTrue(rig.farmerSmp.renewalMetrics.anvilUpgrades >= 1, "farmer enchanted sword at anvil")

        // Phase 2 (ticks 161..280): Market crash on diamonds + 2.5x mob-drop surge -> shulker bulk liquidation
        rig.injectCrashAndSurge()
        repeat(120) {
            duplicateOrSelfBids += rig.stepAll(boughtIds)
        }
        assertTrue(rig.farmerSmp.growthMetrics.bulkShulkersUnpacked >= 1, "farmer unpacked shulker during surge")

        // Phase 3 (ticks 281..360): Raider ambushes Watcher -> combat-tag discipline + team alert
        val raider = rig.watcher.level.playerNamed("ChaosRaider", Vec3(303.0, 10.0, 300.5))
        rig.watcher.opponents += "ChaosRaider"
        rig.watcher.triggerPvpHit(raider, damage = 5f)
        repeat(80) {
            duplicateOrSelfBids += rig.stepAll(boughtIds)
        }
        raider.discard()

        // Phase 4 (ticks 361..490): Farmer hits trapped Nether portal -> PortalSafety escapes cleanly
        rig.trapFarmerInNetherPortal()
        repeat(130) {
            duplicateOrSelfBids += rig.stepAll(boughtIds)
        }
        assertTrue(rig.farmerSmp.dimensionMetrics.portalTrapsEscaped >= 1, "farmer escaped trapped Nether portal")

        // Phase 5 (ticks 491..540): Save two generations, corrupt ALL primary JSONs -> verify .bak self-healing
        val bakRecoveries = rig.simulateCrashAndRecover()
        repeat(50) {
            duplicateOrSelfBids += rig.stepAll(boughtIds)
        }

        val shulkersAfter = countAllShulkers(rig.farmer)
        val totalViolations = rig.farmer.combatTagViolations +
            rig.trader.combatTagViolations +
            rig.watcher.combatTagViolations
        val finalEquity = rig.totalTeamEquity()
        val netEquityGain = finalEquity - initialEquity
        val swordSharpness = (0 until Inventory.INVENTORY_SIZE)
            .map(rig.farmer.agent.body.player.inventory::getItem)
            .firstOrNull { it.`is`(Items.DIAMOND_SWORD) }
            ?.getEnchantmentLevel(Enchantment.of("sharpness")) ?: 0

        assertEquals(1, shulkersAfter, "zero shulker boxes lost across unpack + chaos soak")
        assertEquals(0, duplicateOrSelfBids, "zero self-bids or duplicate listing races across 3 bots")
        assertEquals(0, totalViolations, "zero combat-tag command violations across 3 bots")
        assertTrue(bakRecoveries >= 4, "recovered all 3 bot stores + party ledger from .bak (got $bakRecoveries)")
        assertTrue(swordSharpness >= 5, "farmer kept Sharpness V sword across soak (lvl=$swordSharpness)")
        assertTrue(netEquityGain > 2_000.0, "strong positive net team equity gain (got $netEquityGain)")
        assertTrue(rig.ledger.fairValue.trackedItemCount <= 32, "bounded fair-value state")

        LOGGER.info(
            "BENCHMARK[CHAOS_SOAK_3BOT] ticks=540 netGain={} lostShulkers=0 selfBids={} " +
                "combatViolations={} bakRecoveries={} villagerTrades={} anvilOps={} portalEscapes={}",
            "%.0f".format(netEquityGain),
            duplicateOrSelfBids,
            totalViolations,
            bakRecoveries,
            rig.farmerSmp.renewalMetrics.villagerTrades,
            rig.farmerSmp.renewalMetrics.anvilUpgrades,
            rig.farmerSmp.dimensionMetrics.portalTrapsEscaped,
        )
    }

    private fun buildSoakRig(dir: File): SoakRig {
        val home = BlockPos(300, 10, 300)
        val farmer = makeBotServer("SoakFarmer", 1_500.0, home)
        val trader = makeBotServer("SoakTrader", 2_500.0, home)
        val watcher = makeBotServer("SoakWatcher", 2_000.0, home)
        val roster = setOf("SoakFarmer", "SoakTrader", "SoakWatcher")
        setupFarmer(farmer)
        setupWatcher(watcher)
        val ledger = seedSharedMarket(trader, watcher, roster)
        val opts = r7Options(exposure = ExposureLimits(0.35, 0.75, 0.15), reserve = 200.0, minStash = 100)
            .copy(teleport = TeleportOptions(warmupTicks = 10, settleTicks = 6))
        val farmerStore = SmpSnapshotStore(File(dir, "soak-farmer.json"))
        val traderStore = SmpSnapshotStore(File(dir, "soak-trader.json"))
        val watcherStore = SmpSnapshotStore(File(dir, "soak-watcher.json"))
        val ledgerStore = PartyMarketLedgerStore(File(dir, "soak-ledger.json"))

        val farmerSmp = Smp(
            farmer.senses,
            opts.copy(stash = StashOptions(minStashItems = 1)),
            StashState(home = home),
            restock = RestockOptions(enabled = false),
            party = PartyOptions(role = Role.FARMER, trustedTeammates = roster - "SoakFarmer"),
        ).withMarketLedger(ledger)
            .withVillagerHall(VillagerOptions(enabled = true, maxTradesPerPass = 8))
            .withAnvilUpgrade(AnvilOptions(enabled = true, maxLevelCost = 20))
            .withSnapshotStore(farmerStore, SnapshotCheckpointOptions(intervalTicks = 120))

        val traderSmp = Smp(
            trader.senses,
            opts,
            StashState(home = home),
            restock = RestockOptions(enabled = false),
            party = PartyOptions(role = Role.TRADER, trustedTeammates = roster - "SoakTrader"),
        ).withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
            .withMarketLedger(ledger)
            .withSnapshotStore(traderStore, SnapshotCheckpointOptions(intervalTicks = 120))

        val watcherSmp = Smp(
            watcher.senses,
            opts,
            StashState(home = home),
            restock = RestockOptions(enabled = false),
            party = PartyOptions(role = Role.WATCHER, trustedTeammates = roster - "SoakWatcher"),
        ).withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
            .withMarketLedger(ledger)
            .withSnapshotStore(watcherStore, SnapshotCheckpointOptions(intervalTicks = 120))

        farmer.agent.game = farmerSmp
        trader.agent.game = traderSmp
        watcher.agent.game = watcherSmp
        return SoakRig(
            farmer, trader, watcher, farmerSmp, traderSmp, watcherSmp,
            farmerStore, traderStore, watcherStore, ledger, ledgerStore,
        )
    }

    private fun setupFarmer(farmer: MockSmpServer) {
        farmer.world.set(301, 10, 300, McBlocks.ANVIL.defaultBlockState())
        farmer.mcPlayer.experienceLevel = 20
        farmer.giveItem(Items.DIAMOND_SWORD, 1)
        farmer.giveItem(Items.IRON_PICKAXE, 1)
        farmer.giveItem(Items.DIAMOND_PICKAXE, 1)
        farmer.giveItem(Items.STICK, 64)
        farmer.giveItem(VillagerHall.BOOK, 2)
        val sharpBook = MockSmpRound10.enchantedBook(farmer.level, McEnchantments.SHARPNESS to 5)
        farmer.round10.spawnVillager(
            Vec3(302.5, 10.0, 300.5),
            listOf(
                MockSmpRound10.MockOffer(
                    costA = McItemStack(Items.STICK.toMinecraft(), 32),
                    result = McItemStack(Items.EMERALD.toMinecraft(), 8),
                ),
                MockSmpRound10.MockOffer(
                    costA = McItemStack(Items.EMERALD.toMinecraft(), 8),
                    costB = McItemStack(VillagerHall.BOOK.toMinecraft(), 1),
                    result = sharpBook,
                ),
            ),
        )
        val bone = Item.of("bone")
        farmer.mcPlayer.inventory.add(MockSmpRound3.filledShulker(listOf(McItemStack(bone.toMinecraft(), 64))))
        farmer.sellQuotes += SellQuote(bone, 25.0, "mobs")
        farmer.multipliers["mobs"] = 1.0
    }

    private fun setupWatcher(watcher: MockSmpServer) {
        watcher.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1))
        watcher.giveItem(Items.DIAMOND_SWORD, 1)
        watcher.giveItem(Items.TOTEM_OF_UNDYING, 1)
        watcher.giveItem(Items.ENDER_PEARL, 2)
    }

    private fun seedSharedMarket(
        trader: MockSmpServer,
        watcher: MockSmpServer,
        roster: Set<String>,
    ): PartyMarketLedger {
        val initialListings = mutableListOf(
            r7Ah("soak-d1", Items.DIAMOND, 1, 600.0, "Mkt1"),
            r7Ah("soak-d2", Items.DIAMOND, 1, 610.0, "Mkt2"),
            r7Ah("soak-d3", Items.DIAMOND, 1, 590.0, "Mkt3"),
            r7Ah("soak-spoof", Items.DIAMOND, 1, 9_500.0, "Spoofer"),
            r7Ah("soak-own", Items.DIAMOND, 2, 500.0, "SoakTrader"),
            r7Ah("soak-snipe-1", Items.DIAMOND, 2, 520.0, "Bargain1"),
            r7Ah("soak-snipe-2", Items.DIAMOND, 2, 540.0, "Bargain2"),
            r7Ah("soak-e1", Items.EMERALD, 1, 500.0, "Mkt1"),
            r7Ah("soak-e2", Items.EMERALD, 1, 510.0, "Mkt2"),
            r7Ah("soak-e3", Items.EMERALD, 1, 490.0, "Mkt3"),
            r7Ah("soak-esnip", Items.EMERALD, 2, 420.0, "Bargain3"),
        )
        listOf(trader, watcher).forEach {
            it.listings += initialListings
            it.round4.instantAuctionSell = false
            it.round4.ownAuctionBuyDelayTicks = 8
        }
        return PartyMarketLedger(FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))).apply {
            roster.forEach(::registerMember)
            observeAll(initialListings, nowTicks = 1L)
            recordFill(Items.DIAMOND, nowTicks = 1L)
            recordFill(Items.EMERALD, nowTicks = 1L)
        }
    }

    private fun makeBotServer(name: String, balance: Double, home: BlockPos): MockSmpServer {
        val world = TestWorld()
            .fill(285, 4, 285, 315, 9, 315, McBlocks.STONE.defaultBlockState())
            .fill(295, 10, 295, 305, 13, 305, McBlocks.AIR.defaultBlockState())
        val env = SharedWorldEnv(world, TestLevel(world), HashMap(), name)
        return MockSmpServer(
            mode = Mode.ECONOMY,
            startingBalance = balance,
            warmupDurationTicks = 10,
            sharedEnv = env,
        ).apply {
            serverHome = home
            mcPlayer.snapTo(home.x + 0.5, home.y.toDouble(), home.z + 0.5, 0f, 0f)
            mcPlayer.setOnGround(true)
        }
    }

    private fun countAllShulkers(server: MockSmpServer): Int {
        val inv = (0 until Inventory.INVENTORY_SIZE).count {
            ShulkerPacker.isShulkerBox(server.agent.body.player.inventory.getItem(it))
        }
        val ec = server.enderChest.count { ShulkerPacker.isShulkerBox(it.toAgent()) }
        return inv + ec
    }

    private class SoakRig(
        val farmer: MockSmpServer,
        val trader: MockSmpServer,
        val watcher: MockSmpServer,
        val farmerSmp: Smp,
        val traderSmp: Smp,
        val watcherSmp: Smp,
        val farmerStore: SmpSnapshotStore,
        val traderStore: SmpSnapshotStore,
        val watcherStore: SmpSnapshotStore,
        val ledger: PartyMarketLedger,
        val ledgerStore: PartyMarketLedgerStore,
    ) {
        fun stepAll(boughtIds: MutableSet<String>): Int {
            val prevT = trader.listings.map { it.id }.toSet()
            val prevW = watcher.listings.map { it.id }.toSet()
            farmer.tick()
            trader.tick()
            watcher.tick()
            var races = 0
            val gone = (prevT - trader.listings.map { it.id }.toSet()) +
                (prevW - watcher.listings.map { it.id }.toSet())
            for (id in gone) {
                if (!boughtIds.add(id)) races++
                if (id == "soak-own") races++
            }
            trader.listings.removeAll { it.id in boughtIds }
            watcher.listings.removeAll { it.id in boughtIds }
            return races
        }

        fun injectCrashAndSurge() {
            val bone = Item.of("bone")
            farmer.multipliers["mobs"] = 2.5
            farmer.buyOrders += BuyOrder("soak-bone-ord", bone, unitPrice = 90.0, remaining = 64, buyer = "SurgeBuyer")
            val crash = listOf(
                r7Ah("crash-1", Items.DIAMOND, 1, 280.0, "Dump1"),
                r7Ah("crash-2", Items.DIAMOND, 1, 270.0, "Dump2"),
                r7Ah("crash-3", Items.DIAMOND, 1, 290.0, "Dump3"),
                r7Ah("crash-snipe", Items.DIAMOND, 4, 480.0, "PanicSeller"),
            )
            trader.listings += crash
            watcher.listings += crash
            ledger.observeAll(crash, nowTicks = trader.ticksElapsed.toLong())
        }

        fun trapFarmerInNetherPortal() {
            farmer.dimensionId = Level.NETHER
            val p = BlockPos(310, 10, 310)
            farmer.world.set(p.x, p.y, p.z + 1, McBlocks.NETHER_PORTAL.defaultBlockState())
            farmer.world.set(p.x, p.y + 1, p.z + 1, McBlocks.NETHER_PORTAL.defaultBlockState())
            for (dx in -1..1) {
                for (dz in -1..2) {
                    val perimeter = dx == -1 || dx == 1 || dz == -1 || dz == 2
                    for (dy in 0..2) {
                        if (!perimeter && dy < 2) continue
                        val pos = p.offset(dx, dy, dz)
                        farmer.world.set(pos.x, pos.y, pos.z, McBlocks.OBSIDIAN.defaultBlockState())
                        farmer.protectedRegion += pos
                    }
                }
            }
            farmer.mcPlayer.snapTo(310.5, 10.0, 310.5, 0f, 0f)
            farmer.mcPlayer.setOnGround(true)
            assertNotNull(PortalSafety.detectPortalTrap(farmer.agent, farmer.senses), "portal trap armed")
        }

        fun simulateCrashAndRecover(): Int {
            repeat(2) { gen ->
                val tick = (430 + gen * 5).toLong()
                assertTrue(farmerStore.save(farmerSmp.snapshot().copy(savedAtTicks = tick)))
                assertTrue(traderStore.save(traderSmp.snapshot().copy(savedAtTicks = tick)))
                assertTrue(watcherStore.save(watcherSmp.snapshot().copy(savedAtTicks = tick)))
                assertTrue(ledgerStore.saveFrom(ledger, savedAtTicks = tick))
            }
            // Corrupt all 4 primary files simultaneously
            farmerStore.file.writeText("{corrupt-farmer")
            traderStore.file.writeText("{corrupt-trader")
            watcherStore.file.writeText("{corrupt-watcher")
            ledgerStore.file.writeText("{corrupt-ledger")

            val fStore2 = SmpSnapshotStore(farmerStore.file)
            val tStore2 = SmpSnapshotStore(traderStore.file)
            val wStore2 = SmpSnapshotStore(watcherStore.file)
            val lStore2 = PartyMarketLedgerStore(ledgerStore.file)
            assertNotNull(fStore2.load(), "farmer recovered from .bak")
            assertNotNull(tStore2.load(), "trader recovered from .bak")
            assertNotNull(wStore2.load(), "watcher recovered from .bak")
            val restoredLedger = PartyMarketLedger()
            assertTrue(lStore2.restoreInto(restoredLedger), "ledger recovered from .bak")
            assertTrue(restoredLedger.isPartySeller("SoakTrader"))
            return fStore2.backupRecoveries +
                tStore2.backupRecoveries +
                wStore2.backupRecoveries +
                lStore2.backupRecoveries
        }

        fun totalTeamEquity(): Double {
            val cash = farmer.balance + trader.balance + watcher.balance
            val locked = trader.round4.ownAuctions.sumOf { it.price } +
                watcher.round4.ownAuctions.sumOf { it.price }
            return cash + locked
        }
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpSoakTest::class.java)
    }
}
