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
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.ArbitrageChoice
import net.ccbluex.agent.skills.market.ArbitrageOptions
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.ChainArbitrage
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.SaleChannel
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.alchemy.Potions
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.monster.Blaze as McBlaze
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Quantitative Round 6 SMP benchmarks comparing R5 baseline vs R6 across:
 * 1. Market regime crash adaptation (50% mid-session crash -> half-life decay avoids stale traps, `$0` bad buys)
 * 2. Cross-item snipe-to-chain arbitrage (`/ah` raw snipe -> smoker/crafting -> `/orders` `$/min` uplift over flip)
 * 3. Dimension-aware vault isolation, trapped-portal escape (0 combat-tag violations) & disk JSON snapshot round-trip
 *
 * @agent gemini-4-neon
 */
class SmpRound6ScenariosTest {

    @Test
    fun `market regime crash adaptation avoids stale overpriced traps while keeping spoof immunity`() {
        val r5 = runCrashSession(halfLifeTicks = 0L)
        val r6 = runCrashSession(halfLifeTicks = 40L)

        assertTrue(r5.boughtStaleTrap, "R5 non-decaying baseline falls for the stale $260 trap")
        assertFalse(r6.boughtStaleTrap, "R6 half-life decay avoids the stale $260 trap ($0 bad buys)")
        assertTrue(r6.snipedPostCrashDeal, "R6 continues sniping genuine post-crash deals ($100/each)")
        assertTrue(r6.spoofUntouched, "R6 retains full spoof-spike immunity after decay")
        assertTrue(r6.netProfit > r5.netProfit, "R6 profit (${r6.netProfit}) beats R5 (${r5.netProfit})")
        assertTrue(r6.netProfit >= 250.0, "R6 earns genuine positive post-crash snipe profit (${r6.netProfit})")
        assertEquals(0, r6.combatTagViolations)

        verifyFairValueDecayUnitDynamics()
        LOGGER.info(
            "BENCHMARK[REGIME_CRASH] r5BadTrap={} r5Profit={} r6BadTrap={} r6Profit={} r6Snipes={}",
            r5.boughtStaleTrap,
            "%.0f".format(r5.netProfit),
            r6.boughtStaleTrap,
            "%.0f".format(r6.netProfit),
            r6.snipesExecuted,
        )
    }

    @Test
    fun `cross-item snipe-to-chain arbitrage outperforms direct flip on net dollars per minute`() {
        val server = setupCrossItemArbitrageServer()
        val arbOpts = ArbitrageOptions(reserveBalance = 200.0, minMargin = 0.15, minProfit = 25.0)
        val directFlip = assertNotNull(
            Trading.bestFlips(server.economy, minMargin = 0.15, minProfit = 25.0, reserveBalance = 200.0).firstOrNull(),
        )
        val directPerMin = directFlip.expectedProfit / (50.0 / 1200.0)
        val choice = assertNotNull(Trading.bestArbitrageOpportunity(server.economy, arbOpts))
        val spread = assertIs<ArbitrageChoice.ChainSpread>(choice)
        assertTrue(spread.profitPerMinute > directPerMin, "chain spread $/min beats direct flip")
        assertEquals(SaleChannel.BUY_ORDER, spread.plan.economics.channel)
        assertEquals(Items.DRIED_KELP_BLOCK, spread.plan.output)
        assertEquals(2, spread.plan.outputQuantity)

        val smp = Smp(
            smpSenses = server.senses,
            options = round6EconomyOptions(reserve = 200.0, minProfit = 25.0, cooldown = 6),
            initialStash = StashState(home = BlockPos(300, 10, 300), isSealed = false),
            restock = RestockOptions(enabled = false),
        )
        server.runFor(smp, 240)

        assertTrue(smp.dimensionMetrics.chainArbitragesExecuted >= 1, "executed snipe -> smoke -> craft -> order")
        assertTrue(server.orderRevenue >= 4_000.0, "earned $4,000 order payout (got ${server.orderRevenue})")
        assertEquals(0, server.combatTagViolations)
        verifyAllArbitrageExitChannels()
        LOGGER.info(
            "BENCHMARK[CHAIN_ARBITRAGE] directFlipPerMin={} chainArbPerMin={} upliftPct={} executed={} orderRev={}",
            "%.0f".format(directPerMin),
            "%.0f".format(spread.profitPerMinute),
            "%.1f".format(((spread.profitPerMinute / directPerMin) - 1.0) * 100.0),
            smp.dimensionMetrics.chainArbitragesExecuted,
            "%.0f".format(server.orderRevenue),
        )
    }

    @Test
    fun `dimension-aware vault, trapped-portal escape and disk json snapshot round-trip`(@TempDir dir: File) {
        val file = File(dir, "smp-round6-snapshot.json")
        verifyDiskSnapshotAndDimensionIsolation(file)
        val portal = verifyTrappedPortalDefenseAndEscape()
        verifyDimensionResourceLoops()
        LOGGER.info(
            "BENCHMARK[MULTI_DIM_PORTAL_DISK] snapshotRoundTrip=100% portalEscaped={} portalTp={} tagViolations={}",
            portal.portalTrapsEscaped,
            portal.portalTeleportsExecuted,
            portal.violations,
        )
    }

    private data class CrashRun(
        val boughtStaleTrap: Boolean,
        val snipedPostCrashDeal: Boolean,
        val spoofUntouched: Boolean,
        val netProfit: Double,
        val snipesExecuted: Int,
        val combatTagViolations: Int,
    )

    private fun runCrashSession(halfLifeTicks: Long): CrashRun {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 5_000.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.menus.listingsPerPage = 16
        server.sellQuotes += SellQuote(Items.DIAMOND, 50.0, "default")
        server.listings += (1..10).map { i ->
            ah("pre-$i", Items.DIAMOND, 1, 395.0 + (i % 3) * 5.0, "PreSeller$i")
        }
        val fvOpts = FairValueOptions(
            minSamples = 3,
            minDistinctSellers = 3,
            minSnipeMargin = 0.20,
            halfLifeTicks = halfLifeTicks,
        )
        val smp = Smp(
            smpSenses = server.senses,
            options = round6EconomyOptions(reserve = 500.0, minProfit = 50.0, cooldown = 4),
            initialStash = StashState(home = BlockPos(300, 10, 300), isSealed = false),
            restock = RestockOptions(enabled = false),
        ).withFairValue(fvOpts)
        server.runFor(smp, 16)
        server.listings.clear()
        server.runFor(smp, 140)
        server.listings += listOf(
            ah("crash-1", Items.DIAMOND, 1, 195.0, "CrashSeller1"),
            ah("crash-2", Items.DIAMOND, 1, 200.0, "CrashSeller2"),
            ah("crash-3", Items.DIAMOND, 1, 205.0, "CrashSeller3"),
            ah("stale-trap", Items.DIAMOND, 4, 920.0, "StaleHolder"),
            ah("spoof-spike", Items.DIAMOND, 1, 1_800.0, "SpoofBot"),
        )
        server.runFor(smp, 24)
        server.listings += ah("post-crash-deal", Items.DIAMOND, 4, 400.0, "CrashMispricer")
        server.runFor(smp, 80)
        return CrashRun(
            boughtStaleTrap = server.listings.none { it.id == "stale-trap" },
            snipedPostCrashDeal = server.listings.none { it.id == "post-crash-deal" },
            spoofUntouched = server.listings.any { it.id == "spoof-spike" },
            netProfit = server.balance - 5_000.0,
            snipesExecuted = smp.snipeMetrics.snipesExecuted,
            combatTagViolations = server.combatTagViolations,
        )
    }

    private fun verifyFairValueDecayUnitDynamics() {
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3, halfLifeTicks = 100L))
        tracker.observeAll((1..6).map { ah("init-$it", Items.DIAMOND, 1, 400.0, "Init$it") }, nowTicks = 10L)
        assertEquals(400.0, assertNotNull(tracker.estimate(Items.DIAMOND, 10L)).fairValue, 1.0)
        tracker.observeAll(
            listOf(
                ah("surge-1", Items.DIAMOND, 1, 700.0, "SurgeA"),
                ah("surge-2", Items.DIAMOND, 1, 710.0, "SurgeB"),
                ah("surge-3", Items.DIAMOND, 1, 690.0, "SurgeC"),
            ),
            nowTicks = 450L,
        )
        val surged = assertNotNull(tracker.estimate(Items.DIAMOND, 450L))
        assertTrue(surged.isConfident && surged.fairValue >= 600.0, "adapts upward on multi-seller surge: $surged")
        assertTrue(tracker.isSpoofSpike(Items.DIAMOND, 3_000.0, 450L), "spoof spike still rejected after surge")
    }

    private fun setupCrossItemArbitrageServer(): MockSmpServer {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 2_000.0)
        server.serverHome = BlockPos(300, 10, 300)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.menus.listingsPerPage = 12
        server.world.set(300, 10, 301, McBlocks.CRAFTING_TABLE.defaultBlockState())
        server.world.set(301, 10, 300, McBlocks.SMOKER.defaultBlockState())
        server.giveItem(Items.COAL, 8)
        server.listings += listOf(
            ah("direct-cane", Items.SUGAR_CANE, 16, 160.0, "CaneSeller"),
            ah("raw-kelp-snipe", Items.KELP, 18, 90.0, "KelpSeller"),
            Listing("shop-coal", TestInventories.stack(Items.COAL, 8), 320.0, ListingSource.SHOP),
        )
        server.buyOrders += listOf(
            BuyOrder("ord-cane", Items.SUGAR_CANE, unitPrice = 15.0, remaining = 16, buyer = "SmallFlip"),
            BuyOrder("ord-kelp-blk", Items.DRIED_KELP_BLOCK, unitPrice = 2_000.0, remaining = 8, buyer = "BulkBuyer"),
        )
        return server
    }

    private fun verifyAllArbitrageExitChannels() {
        val multEcon = object : Economy {
            override val balance = 2_000.0
            override fun sellMultiplier(category: String) = if (category == "blocks") 3.0 else 1.0
            override val listings = listOf(ah("cheap-bamboo", Items.BAMBOO, 27, 90.0, "BambooSeller"))
            override val sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 100.0, "blocks"))
        }
        val directPlan = assertNotNull(ChainArbitrage.bestChainArbitrage(multEcon).firstOrNull())
        assertEquals(SaleChannel.DIRECT_SELL, directPlan.economics.channel)
        assertEquals(900.0, directPlan.economics.grossRevenue, 1e-6)
        val ahEcon = object : Economy {
            override val balance = 2_000.0
            override val listings = listOf(
                ah("cheap-cane", Items.SUGAR_CANE, 9, 45.0, "CaneFarmer"),
                ah("rival-paper", Items.PAPER, 9, 900.0, "PaperRival"),
            )
        }
        val ahPlan = assertNotNull(ChainArbitrage.bestChainArbitrage(ahEcon).firstOrNull())
        assertEquals(SaleChannel.AUCTION_HOUSE, ahPlan.economics.channel)
        assertTrue(ahPlan.economics.costs.auctionFee > 0.0 && ahPlan.economics.expectedNetProfit > 600.0)
    }

    private fun verifyDiskSnapshotAndDimensionIsolation(file: File) {
        val (server, first, chest) = SmpRound4Fixtures.buildPartialOrderMultiTripScenario()
        var steps = 0
        while (server.buyOrders.single().remaining > 128 && steps < 120) {
            server.runFor(first, 1)
            steps++
        }
        server.runFor(first, 4)
        val netherVault = StashState(
            home = BlockPos(40, 64, 40),
            chest = BlockPos(41, 64, 40),
            isSealed = true,
            stashedItems = 12,
            sealPos = BlockPos(40, 66, 40),
            dimensionId = Level.NETHER,
        )
        val rawSnap = first.snapshot()
        val allStashes = rawSnap.stash.dimensionStashes + (Level.NETHER to netherVault)
        val multiDimSnap = rawSnap.copy(stash = rawSnap.stash.copy(dimensionStashes = allStashes))
        SmpSnapshotCodec.save(file, multiDimSnap)
        assertTrue(file.isFile && file.parentFile?.listFiles()?.none { it.name.endsWith(".tmp") } == true)
        val rawJson = file.readText()
        assertTrue("\"schemaVersion\": ${SmpSnapshotCodec.CURRENT_SCHEMA_VERSION}" in rawJson)
        assertEquals(multiDimSnap, SmpSnapshotCodec.decode(rawJson.replaceFirst("{", "{\"unknownKey\": 1, ")))
        assertNull(SmpSnapshotCodec.decode("{truncated"))
        assertNull(SmpSnapshotCodec.decode("""{"schemaVersion": 99}"""))
        val reloaded = assertNotNull(SmpSnapshotCodec.load(file))
        assertEquals(multiDimSnap, reloaded)
        first.stop(server.agent)
        server.agent.game = null
        server.dimensionId = Level.NETHER
        val noRestock = RestockOptions(enabled = false)
        val resumed = Smp(server.senses, round6EconomyOptions(500.0, 25.0, 6), restock = noRestock)
        resumed.restore(reloaded)
        assertEquals(netherVault, resumed.stashIn(Level.NETHER))
        assertEquals(BlockPos(300, 10, 300), resumed.stashIn(Level.OVERWORLD)?.home)
        assertNull(Evacuation.detectCompromise(server.agent, server.senses, reloaded.stash.stash, Options()))
        server.dimensionId = Level.OVERWORLD
        server.runFor(resumed, 200)
        assertEquals(0, server.buyOrders.single().remaining, "disk-reloaded session finished exact 128/192 remainder")
        assertEquals(0, server.chests[chest]?.sumOf { if (it.isEmpty) 0 else it.count } ?: 0)
    }

    private data class PortalResult(val portalTrapsEscaped: Int, val portalTeleportsExecuted: Int, val violations: Int)

    private fun verifyTrappedPortalDefenseAndEscape(): PortalResult {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 1_000.0, warmupDurationTicks = 6)
        server.dimensionId = Level.NETHER
        server.serverHome = BlockPos(320, 10, 320)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        buildTrappedPortalCage(server, center = BlockPos(300, 10, 300), protectCage = true)
        server.mcPlayer.inventory.setItem(8, McItemStack(Items.TOTEM_OF_UNDYING.toMinecraft(), 1))
        server.mcPlayer.inventory.add(MockSmpRound3.potion(Potions.FIRE_RESISTANCE, splash = true))
        server.combatTagTicks = 20

        val trap = assertNotNull(PortalSafety.detectPortalTrap(server.agent, server.senses))
        assertTrue(PortalHazardKind.OBSIDIAN_CAGE in trap.hazards)
        assertTrue(PortalHazardKind.LAVA_TRAP in trap.hazards)

        val smp = Smp(
            smpSenses = server.senses,
            options = Options(
                teleport = TeleportOptions(warmupTicks = 6, settleTicks = 8),
                farm = FarmOptions(dryKelp = false),
            ),
            initialStash = StashState(home = BlockPos(320, 10, 320), dimensionId = Level.NETHER),
            restock = RestockOptions(enabled = false),
        )
        server.runFor(smp, 80)

        assertEquals(0, server.combatTagViolations, "never fired /home or /rtp during active combat tag")
        assertTrue(server.agent.body.player.hasEffect(MobEffects.FIRE_RESISTANCE), "pre-buffed fire resistance")
        assertTrue(
            server.agent.body.player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING),
            "equipped offhand totem inside portal trap",
        )
        assertNull(PortalSafety.detectPortalTrap(server.agent, server.senses), "escaped trapped Nether portal")
        assertTrue(smp.dimensionMetrics.portalTrapsEscaped >= 1)
        assertTrue(smp.dimensionMetrics.portalTeleportsExecuted >= 1)
        return PortalResult(
            smp.dimensionMetrics.portalTrapsEscaped,
            smp.dimensionMetrics.portalTeleportsExecuted,
            server.combatTagViolations,
        )
    }

    private fun buildTrappedPortalCage(server: MockSmpServer, center: BlockPos, protectCage: Boolean) {
        server.world.set(center.x, center.y, center.z + 1, McBlocks.NETHER_PORTAL.defaultBlockState())
        server.world.set(center.x + 1, center.y - 1, center.z, McBlocks.LAVA.defaultBlockState())
        for (dx in -1..1) {
            for (dz in -1..2) {
                val perimeter = dx == -1 || dx == 1 || dz == -1 || dz == 2
                for (dy in 0..2) {
                    if (!perimeter && dy < 2) continue
                    val pos = center.offset(dx, dy, dz)
                    server.world.set(pos.x, pos.y, pos.z, McBlocks.OBSIDIAN.defaultBlockState())
                    if (protectCage) server.protectedRegion += pos
                }
            }
        }
    }

    private fun verifyDimensionResourceLoops() {
        val server = MockSmpServer(mode = Mode.ECONOMY)
        val center = BlockPos(300, 10, 300)
        server.dimensionId = Level.NETHER
        server.world.set(303, 10, 300, McBlocks.NETHER_QUARTZ_ORE.defaultBlockState())
        server.world.set(304, 10, 300, McBlocks.NETHER_GOLD_ORE.defaultBlockState())
        server.level.add(McBlaze(EntityTypes.BLAZE, server.level).apply { snapTo(306.5, 10.0, 300.5, 0f, 0f) })
        val kinds = PortalSafety.findDimensionResources(server.agent.body.level, center, 12.0).map { it.kind }.toSet()
        assertTrue(DimensionResourceKind.NETHER_QUARTZ in kinds && DimensionResourceKind.NETHER_GOLD in kinds)
        assertTrue(DimensionResourceKind.NETHER_BLAZE in kinds)
        val rtpStep = PortalSafety.dimensionRtpPlan(server.senses, Level.NETHER)?.menuSteps?.singleOrNull()
        assertEquals("Nether", (rtpStep as? MenuButton.ByName)?.text)
        server.dimensionId = Level.END
        server.world.set(302, 11, 302, McBlocks.CHORUS_FLOWER.defaultBlockState())
        assertTrue(
            PortalSafety.findDimensionResources(server.agent.body.level, center, 12.0)
                .any { it.kind == DimensionResourceKind.END_CHORUS },
        )
        assertEquals(DimensionResourceKind.END_CHORUS, PortalSafety.recommendedResourceKind(Level.END))
    }

    private fun round6EconomyOptions(reserve: Double, minProfit: Double, cooldown: Int): Options = Options(
        economy = EconomyOptions(
            reserveBalance = reserve,
            minFlipProfit = minProfit,
            shopMenu = MenuSpec(pageDelayTicks = 1),
            orderMenu = MenuSpec(pageDelayTicks = 1),
            sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
            live = LiveMarketOptions(scanIntervalTicks = 0, auctionCooldownTicks = cooldown),
        ),
        farm = FarmOptions(dryKelp = false),
    )

    private fun ah(id: String, item: Item, count: Int, price: Double, seller: String) =
        Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound6ScenariosTest::class.java)
    }
}
