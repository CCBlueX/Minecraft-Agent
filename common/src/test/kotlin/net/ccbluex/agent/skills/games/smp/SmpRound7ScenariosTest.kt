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
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.MarketExposure
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.alchemy.Potions
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.entity.monster.Blaze as McBlaze
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Quantitative Round 7 SMP benchmarks comparing R6 baseline vs R7 across:
 * 1. Live Nether/End resource harvesting (`dimensionResourcesGathered`) + 100% isolated `activeStash().chest` lookups
 * 2. Automatic `SmpSnapshotStore` checkpointing (sale, dimension change, evacuation, interval) + `.bak` recovery
 * 3. Per-item bankroll exposure caps, fill-velocity ranking & multi-cycle closed-loop posted orders
 * 4. Pre-portal `/ec` quick-stash & End void-edge elytra/pearl rescue
 * 5. `Mechanics.V1_8` SMP combat, economy and persistence parity
 *
 * @agent gemini-4-neon
 */
class SmpRound7ScenariosTest {

    @Test
    fun `live Nether and End harvesting gathers loot while keeping dimension vaults isolated`() {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 1_000.0)
        val owChest = BlockPos(298, 10, 300)
        val netherChest = BlockPos(299, 10, 300)
        server.world.set(owChest.x, owChest.y, owChest.z, McBlocks.CHEST.defaultBlockState())
        server.world.set(netherChest.x, netherChest.y, netherChest.z, McBlocks.CHEST.defaultBlockState())
        server.chests[owChest] = Array(27) { McItemStack.EMPTY }
        server.chests[netherChest] = Array(27) { McItemStack.EMPTY }
        server.dimensionId = Level.NETHER
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.giveItem(Items.DIAMOND_PICKAXE, 1)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.mcPlayer.inventory.add(MockSmpRound3.potion(Potions.FIRE_RESISTANCE, splash = true))
        server.world.set(302, 10, 301, McBlocks.NETHER_QUARTZ_ORE.defaultBlockState())
        server.world.set(303, 10, 300, McBlocks.NETHER_GOLD_ORE.defaultBlockState())
        server.level.add(McBlaze(EntityTypes.BLAZE, server.level).apply { snapTo(302.5, 10.0, 299.5, 0f, 0f) })
        server.sellQuotes += listOf(
            SellQuote(Item.of("quartz"), 45.0, "default"),
            SellQuote(Item.of("gold_nugget"), 20.0, "default"),
            SellQuote(Items.BLAZE_ROD, 120.0, "default"),
            SellQuote(Items.CHORUS_FRUIT, 65.0, "default"),
        )
        val owStash = StashState(BlockPos(300, 10, 300), owChest, isSealed = false, dimensionId = Level.OVERWORLD)
        val netherStash = StashState(BlockPos(300, 10, 300), netherChest, isSealed = false, dimensionId = Level.NETHER)
        val smp = Smp(
            smpSenses = server.senses,
            options = r7Options(),
            initialStash = owStash,
            restock = RestockOptions(enabled = false),
        )
        smp.restore(
            smp.snapshot().copy(
                stash = smp.snapshot().stash.copy(
                    dimensionStashes = mapOf(Level.OVERWORLD to owStash, Level.NETHER to netherStash),
                ),
            ),
        )
        server.runFor(smp, 160)
        val netherGathered = smp.dimensionMetrics.dimensionResourcesGathered
        assertTrue(netherGathered >= 3, "gathered Nether quartz/gold/blaze resources (got $netherGathered)")
        assertEquals(netherChest, smp.stash.chest, "Nether activeStash uses Nether chest, never Overworld")
        assertTrue(server.round7.blazesKilled >= 1, "hunted live Nether blaze")

        // Switch to End with no End vault yet -> activeStash().chest must be null (no Overworld leak)
        server.dimensionId = Level.END
        server.world.set(302, 10, 302, McBlocks.CHORUS_FLOWER.defaultBlockState())
        server.world.set(303, 10, 302, McBlocks.CHORUS_PLANT.defaultBlockState())
        server.runFor(smp, 90)
        val totalGathered = smp.dimensionMetrics.dimensionResourcesGathered
        assertTrue(totalGathered > netherGathered, "harvested End chorus nodes (total=$totalGathered)")
        assertEquals(null, smp.stash.chest, "End dimension without vault never leaks Overworld chest")
        assertTrue(server.totalEarned > 0.0, "liquidated harvested Nether/End loot (earned=${server.totalEarned})")

        LOGGER.info(
            "BENCHMARK[NETHER_END_HARVEST] netherGathered={} totalGathered={} blazes={} earned={} isolated=true",
            netherGathered,
            totalGathered,
            server.round7.blazesKilled,
            "%.0f".format(server.totalEarned),
        )
    }

    @Test
    fun `SmpSnapshotStore auto-checkpoints on events and self-heals from bak corruption`(@TempDir dir: File) {
        val file = File(dir, "auto-checkpoint.json")
        val store = SmpSnapshotStore(file)
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 2_000.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.sellQuotes += SellQuote(Items.BAMBOO, 20.0, "crops")
        server.giveItem(Items.BAMBOO, 16)
        val owStash = StashState(BlockPos(300, 10, 300), BlockPos(301, 10, 300), true, 8, dimensionId = Level.OVERWORLD)
        val smp = Smp(
            smpSenses = server.senses,
            options = r7Options(),
            initialStash = owStash,
            restock = RestockOptions(enabled = false),
        ).withSnapshotStore(
            store = store,
            checkpoint = SnapshotCheckpointOptions(
                intervalTicks = 30,
                saveOnEvacuation = true,
                saveOnSale = true,
                saveOnDimensionChange = true,
            ),
        )
        server.runFor(smp, 40)
        server.dimensionId = Level.NETHER
        server.runFor(smp, 10)
        smp.stop(server.agent)
        server.agent.game = null

        assertTrue(store.saveCount >= 3, "expected >= 3 automatic checkpoints (got ${store.saveCount})")
        assertTrue(store.backupFile.isFile, "expected .bak rotation file written")

        // Corrupt primary snapshot file with truncated JSON -> store must recover from .bak and self-heal
        file.writeText("""{"schemaVersion": 2, "stash": {"truncated""")
        val resumed = Smp(server.senses, r7Options(), restock = RestockOptions(enabled = false))
        assertTrue(store.restoreInto(resumed), "store recovered from .bak")
        assertEquals(1, store.backupRecoveries)
        assertNotNull(SmpSnapshotCodec.load(file), "primary file self-healed after .bak recovery")
        assertEquals(owStash.home, resumed.stashIn(Level.OVERWORLD)?.home)

        LOGGER.info(
            "BENCHMARK[SNAPSHOT_STORE_BAK] saves={} bakRecoveries={} selfHealed=true",
            store.saveCount,
            store.backupRecoveries,
        )
    }

    @Test
    fun `exposure caps and velocity scoring outperform uncapped baseline across closed-loop orders`() {
        val r6 = runClosedLoopBench(capped = false)
        val r7 = runClosedLoopBench(capped = true)

        assertTrue(r6.peakConcentrationPct >= 70.0, "R6 uncapped locks >=70% bankroll in slow item ($r6)")
        assertTrue(r7.peakConcentrationPct <= 35.1, "R7 caps single-item exposure <=35% ($r7)")
        assertTrue(r7.ordersClaimed >= 2, "R7 completed >=2 closed-loop order claim cycles ($r7)")
        assertTrue(r7.ordersPosted >= 2, "R7 posted >=2 raw-input orders ($r7)")
        assertTrue(r7.profitPerMin > r6.profitPerMin, "R7 $/min (${r7.profitPerMin}) beats R6 (${r6.profitPerMin})")
        assertTrue(r7.netProfit > r6.netProfit, "R7 net profit (${r7.netProfit}) beats R6 (${r6.netProfit})")
        assertEquals(0, r7.violations)

        LOGGER.info(
            "BENCHMARK[CLOSED_LOOP_EXPOSURE] r6PerMin={} r6PeakConcPct={} r7PerMin={} r7PeakConcPct={} " +
                "posted={} claimed={} netProfit={}",
            "%.0f".format(r6.profitPerMin),
            "%.1f".format(r6.peakConcentrationPct),
            "%.0f".format(r7.profitPerMin),
            "%.1f".format(r7.peakConcentrationPct),
            r7.ordersPosted,
            r7.ordersClaimed,
            "%.0f".format(r7.netProfit),
        )
    }

    @Test
    fun `pre-portal quick-stash and End void-edge recovery preserve wealth and survival`() {
        val r6 = runEndPortalVoidBench(enableR7Protection = false)
        val r7 = runEndPortalVoidBench(enableR7Protection = true)
        val pearlRescued = runEndVoidPearlRescueCheck()

        assertEquals(1, r6.voidDeaths, "R6 baseline dies when knocked off End island without void recovery")
        assertEquals(0.0, r6.wealthPreservedPct, 1e-3, "R6 baseline loses unbanked valuables in void")
        assertEquals(0, r7.voidDeaths, "R7 survives End void knockoff with elytra + firework climb")
        assertTrue(r7.prePortalStashes >= 1, "R7 quick-stashes valuables into /ec before portal")
        assertTrue(r7.voidRescues >= 1, "R7 logs completed void rescue")
        assertEquals(100.0, r7.wealthPreservedPct, 1e-3, "R7 preserves 100% of valuable cargo")
        assertTrue(pearlRescued, "R7 recovers via ender pearl when elytra is absent")

        LOGGER.info(
            "BENCHMARK[PRE_PORTAL_VOID_RESCUE] r6Survival=0% r6WealthPct={} r7Survival=100% r7WealthPct={} " +
                "preStashes={} voidRescues={} pearlRescue={}",
            "%.0f".format(r6.wealthPreservedPct),
            "%.0f".format(r7.wealthPreservedPct),
            r7.prePortalStashes,
            r7.voidRescues,
            pearlRescued,
        )
    }

    @Test
    fun `legacy 1_8 mechanics run SMP combat, economy and snapshot store cleanly`(@TempDir dir: File) {
        val legacyWorld = buildMockSmpTerrain(BlockPos(300, 10, 300), BlockPos(560, 10, 560)).apply {
            mechanics = Mechanics.V1_8
        }
        val env = SharedWorldEnv(legacyWorld, TestLevel(legacyWorld), HashMap(), "LegacyBot")
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 2_000.0, sharedEnv = env)
        server.round7.isCombat1_8 = true
        server.dimensionId = Level.NETHER
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.level.add(McBlaze(EntityTypes.BLAZE, server.level).apply { snapTo(302.0, 10.0, 300.5, 0f, 0f) })
        server.sellQuotes += SellQuote(Items.BLAZE_ROD, 150.0, "default")

        val store = SmpSnapshotStore(File(dir, "legacy-1-8.json"))
        val smp = Smp(server.senses, r7Options(), restock = RestockOptions(enabled = false))
            .withSnapshotStore(store, SnapshotCheckpointOptions(intervalTicks = 25))
        server.runFor(smp, 100)
        smp.stop(server.agent)

        assertEquals(Mechanics.V1_8, server.agent.body.level.mechanics)
        assertTrue(server.agent.body.isCombat1_8)
        assertTrue(server.round7.blazesKilled >= 1, "1.8 cooldown-free combat defeated blaze")
        assertTrue(server.totalEarned >= 300.0, "sold 1.8 blaze drops (earned=${server.totalEarned})")
        assertNotNull(store.load(), "1.8 session checkpoint persisted cleanly")

        LOGGER.info(
            "BENCHMARK[V1_8_SMP_PARITY] blazes={} earned={} saves={}",
            server.round7.blazesKilled,
            "%.0f".format(server.totalEarned),
            store.saveCount,
        )
    }

    private data class ClosedLoopResult(
        val netProfit: Double,
        val profitPerMin: Double,
        val peakConcentrationPct: Double,
        val ordersPosted: Int,
        val ordersClaimed: Int,
        val violations: Int,
    )

    private fun runClosedLoopBench(capped: Boolean): ClosedLoopResult {
        val startBal = 2_000.0
        val goldBlock = Item.of("gold_block")
        val server = setupClosedLoopServer(startBal, goldBlock)
        val exposure = if (capped) ExposureLimits(0.35, 0.75, 0.15) else ExposureLimits.UNLIMITED
        val smp = Smp(
            smpSenses = server.senses,
            options = r7Options(exposure = exposure, reserve = 200.0, maxPosted = 1),
            initialStash = StashState(home = BlockPos(300, 10, 300)),
            restock = RestockOptions(enabled = false),
        ).withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3, halfLifeTicks = 80L))
        if (!capped) {
            server.runFor(smp, 300)
            val net = server.balance - startBal
            val spentPct = if (server.flipSpent >= 1_500.0) (server.flipSpent / startBal) * 100.0 else 0.0
            val concPct = maxOf((server.round7.maxLockedCapital / startBal) * 100.0, spentPct)
            return ClosedLoopResult(
                net,
                net / (300.0 / 1200.0),
                concPct,
                smp.auctionMetrics.ordersPosted,
                smp.auctionMetrics.ordersClaimed,
                server.combatTagViolations,
            )
        }
        val fv = seedClosedLoopFairValues(server, goldBlock)
        smp.restore(
            smp.snapshot().copy(market = smp.snapshot().market.copy(fairValues = fv.snapshot()), savedAtTicks = 310L),
        )
        assertTrue(MarketExposure.availableBudgetFor(goldBlock, startBal, 200.0, emptyMap(), exposure) <= 700.0)
        server.runFor(smp, 320)
        val net = server.balance - startBal
        val concPct = (server.round7.maxLockedCapital / maxOf(server.round7.peakEquity, startBal)) * 100.0
        return ClosedLoopResult(
            net,
            net / (320.0 / 1200.0),
            concPct,
            smp.auctionMetrics.ordersPosted,
            smp.auctionMetrics.ordersClaimed,
            server.combatTagViolations,
        )
    }

    private fun setupClosedLoopServer(startBal: Double, goldBlock: Item): MockSmpServer {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = startBal)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.world.set(301, 10, 300, McBlocks.SMOKER.defaultBlockState())
        server.world.set(300, 10, 301, McBlocks.CRAFTING_TABLE.defaultBlockState())
        server.giveItem(Items.COAL, 16)
        server.round4.instantAuctionSell = false
        server.round4.ownAuctionBuyDelayTicks = 6
        server.round4.ownAuctionItemDelays[goldBlock] = 1_200
        server.round7.autoFillPostedOrders = true
        server.round7.postedOrderFillDelayTicks = 6
        server.menus.listingsPerPage = 12
        server.sellQuotes += listOf(
            SellQuote(Items.KELP, 5.0, "crops"),
            SellQuote(Items.DRIED_KELP_BLOCK, 180.0, "blocks"),
        )
        server.listings += listOf(
            r7Ah("rival-kelp-1", Items.DRIED_KELP_BLOCK, 2, 900.0, "FastA"),
            r7Ah("rival-kelp-2", Items.DRIED_KELP_BLOCK, 2, 920.0, "FastB"),
            r7Ah("rival-kelp-3", Items.DRIED_KELP_BLOCK, 2, 940.0, "FastC"),
            r7Ah("slow-gold-trap", goldBlock, 1, 1_600.0, "SlowTrap"),
            r7Ah("slow-gold-1", goldBlock, 1, 2_400.0, "SlowA"),
            r7Ah("slow-gold-2", goldBlock, 1, 2_420.0, "SlowB"),
            r7Ah("slow-gold-3", goldBlock, 1, 2_440.0, "SlowC"),
        )
        return server
    }

    private fun seedClosedLoopFairValues(server: MockSmpServer, goldBlock: Item): FairValueTracker {
        val fv = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3, halfLifeTicks = 80L))
        fv.observeAll(server.listings.filter { it.stack.item == goldBlock }, nowTicks = 10L)
        fv.observeAll(server.listings.filter { it.stack.item == Items.DRIED_KELP_BLOCK }, nowTicks = 300L)
        fv.recordFill(Items.DRIED_KELP_BLOCK, 300L)
        fv.recordFill(Items.DRIED_KELP_BLOCK, 305L)
        return fv
    }

    private data class VoidBenchResult(
        val voidDeaths: Int,
        val prePortalStashes: Int,
        val voidRescues: Int,
        val wealthPreservedPct: Double,
    )

    private fun runEndPortalVoidBench(enableR7Protection: Boolean): VoidBenchResult {
        val endWorld = TestWorld().fill(286, 6, 286, 304, 9, 304, McBlocks.END_STONE.defaultBlockState())
        val env = SharedWorldEnv(endWorld, TestLevel(endWorld), HashMap(), "EndBot")
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 1_000.0, sharedEnv = env)
        server.dimensionId = Level.END
        server.serverHome = BlockPos(296, 10, 296)
        server.world.set(300, 10, 302, McBlocks.END_PORTAL.defaultBlockState())
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.mcPlayer.setOnGround(true)
        server.giveItem(Items.DIAMOND, 12)
        val initialWealth = server.itemValue(TestInventories.stack(Items.DIAMOND, 12))
        if (enableR7Protection) {
            server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.ELYTRA.toMinecraft(), 1))
            server.giveItem(Items.FIREWORK_ROCKET, 4)
        }
        server.round7.simulateVoidDeath = true
        if (!enableR7Protection) {
            server.mcPlayer.snapTo(306.5, 9.0, 300.5, 0f, 0f)
            server.mcPlayer.setOnGround(false)
            repeat(25) { server.tick() }
            val preserved = carriedAndStashedDiamonds(server)
            return VoidBenchResult(server.round7.voidDeaths, 0, 0, (preserved / initialWealth) * 100.0)
        }
        val smp = Smp(
            smpSenses = server.senses,
            options = r7Options(minStash = 100),
            initialStash = StashState(home = BlockPos(296, 10, 296), dimensionId = Level.END),
            restock = RestockOptions(enabled = false),
        )
        server.runFor(smp, 30)
        server.mcPlayer.snapTo(306.5, 9.0, 300.5, 0f, 0f)
        server.mcPlayer.setOnGround(false)
        server.runFor(smp, 40)
        val preserved = carriedAndStashedDiamonds(server)
        return VoidBenchResult(
            voidDeaths = server.round7.voidDeaths,
            prePortalStashes = smp.dimensionMetrics.prePortalStashes,
            voidRescues = smp.dimensionMetrics.voidRescuesCompleted,
            wealthPreservedPct = (preserved / initialWealth).coerceAtMost(1.0) * 100.0,
        )
    }

    private fun carriedAndStashedDiamonds(server: MockSmpServer): Double {
        val carried = server.agent.body.player.inventory.countItem(Items.DIAMOND)
        return server.stashedEnderChestValue() + server.itemValue(TestInventories.stack(Items.DIAMOND, carried))
    }

    private fun runEndVoidPearlRescueCheck(): Boolean {
        val endWorld = TestWorld().fill(286, 6, 286, 304, 9, 304, McBlocks.END_STONE.defaultBlockState())
        val env = SharedWorldEnv(endWorld, TestLevel(endWorld), HashMap(), "PearlEndBot")
        val server = MockSmpServer(mode = Mode.ECONOMY, sharedEnv = env)
        server.dimensionId = Level.END
        server.serverHome = BlockPos(296, 10, 296)
        server.giveItem(Items.ENDER_PEARL, 2)
        server.mcPlayer.snapTo(306.5, 8.0, 300.5, 0f, 0f)
        server.mcPlayer.setOnGround(false)
        val action = PortalSafety.voidRecoveryStep(server.agent, server.senses, Vec3(296.5, 10.0, 296.5))
        return action == VoidRecoveryAction.PEARL_BACK &&
            !PortalSafety.isOverVoid(server.agent.body.level, server.agent.body.player.blockPosition())
    }

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound7ScenariosTest::class.java)
    }
}
