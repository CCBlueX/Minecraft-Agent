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

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Unit tests for [FairValueTracker]: rolling median + IQR-clamped EWMA fair value, per-seller deduplication,
 * genuine underpriced `/ah` sniping, spoof-spike and single-seller bait rejection, shop-ceiling guards and
 * snapshot/restore persistence.
 *
 * @agent gemini-4-neon
 */
class MarketFairValueTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `clamps 10x spoof spikes and snipes genuine underpriced listing after tax`() {
        val tracker = FairValueTracker(
            FairValueOptions(minSamples = 3, minDistinctSellers = 3, minSnipeMargin = 0.20),
        )
        val listings = listOf(
            // Adversarial leading 10x spikes from one scammer must not poison baseline
            ah("spoof-1", Items.DIAMOND, 1, 4_000.0, "ScammerOne"),
            ah("spoof-2", Items.DIAMOND, 1, 4_200.0, "ScammerOne"),
            ah("spoof-3", Items.DIAMOND, 1, 4_500.0, "ScammerOne"),
            ah("bait-1", Items.DIAMOND, 1, 850.0, "ScammerOne"),
            // Four honest sellers establish ~$400 fair value
            ah("honest-1", Items.DIAMOND, 4, 1_560.0, "TraderA"),
            ah("honest-2", Items.DIAMOND, 4, 1_600.0, "TraderB"),
            ah("honest-3", Items.DIAMOND, 4, 1_640.0, "TraderC"),
            ah("honest-4", Items.DIAMOND, 4, 1_680.0, "TraderD"),
            // Genuine mispriced stack at $160/ea (60% below fair value)
            ah("snipe-1", Items.DIAMOND, 4, 640.0, "Mispricer"),
        )
        val econ = simpleEconomy(balance = 5_000.0, listings = listings)
        val snipes = tracker.bestSnipes(econ, reserveBalance = 500.0, taxRate = 0.05, undercutRatio = 0.05)

        val est = assertNotNull(tracker.estimate(Items.DIAMOND))
        assertTrue(est.isConfident, "4 honest sellers + mispricer + scammer reaches confidence")
        assertTrue(est.fairValue in 380.0..430.0, "fair value resisted 10x spoof spikes: ${est.fairValue}")
        assertTrue(tracker.isSpoofSpike(Items.DIAMOND, 4_000.0), "10x listing flagged as spoof spike")
        assertTrue(tracker.isListingOverpriced(listings[3], 1.25), "overpriced bait flagged")
        assertEquals(1, snipes.size, "only genuine underpriced listing selected: $snipes")
        assertEquals("snipe-1", snipes.single().listing.id)
        assertTrue(snipes.single().expectedNetProfit >= 700.0, "net profit reflects AH tax & undercut")
        assertTrue(tracker.rejectedBaitCount >= 4, "spoof & bait listings counted (${tracker.rejectedBaitCount})")
    }

    @Test
    fun `rejects single-seller fake-market manipulation trap with zero spent`() {
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val trapListings = listOf(
            ah("trap-anchor-1", Items.EMERALD, 1, 10_000.0, "WashTrader"),
            ah("trap-anchor-2", Items.EMERALD, 1, 9_800.0, "WashTrader"),
            ah("trap-anchor-3", Items.EMERALD, 1, 10_200.0, "WashTrader"),
            ah("trap-anchor-4", Items.EMERALD, 1, 9_900.0, "WashTrader"),
            ah("trap-bait", Items.EMERALD, 1, 2_500.0, "WashTrader"),
        )
        val econ = simpleEconomy(balance = 20_000.0, listings = trapListings)
        val snipes = tracker.bestSnipes(econ, reserveBalance = 500.0)

        val est = assertNotNull(tracker.estimate(Items.EMERALD))
        assertEquals(1, est.distinctSellers, "same seller collapsed to 1 distinct seller")
        assertFalse(est.isConfident, "single-seller wash trap never achieves confidence")
        assertTrue(snipes.isEmpty(), "zero snipes against single-seller wash trap")
        assertTrue(tracker.rejectedBaitCount >= 1, "trap recorded as rejected bait")
    }

    @Test
    fun `refuses to snipe auction above infinite shop price ceiling`() {
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val listings = listOf(
            Listing("shop-pearl", TestInventories.stack(Items.ENDER_PEARL, 1), 100.0, ListingSource.SHOP),
            ah("p-1", Items.ENDER_PEARL, 1, 400.0, "Seller1"),
            ah("p-2", Items.ENDER_PEARL, 1, 410.0, "Seller2"),
            ah("p-3", Items.ENDER_PEARL, 1, 420.0, "Seller3"),
            ah("p-fake-deal", Items.ENDER_PEARL, 1, 150.0, "Seller4"),
        )
        val econ = simpleEconomy(balance = 5_000.0, listings = listings)
        val snipes = tracker.bestSnipes(econ, reserveBalance = 100.0, minProfit = 20.0)
        assertTrue(snipes.isEmpty(), "never snipe $150 AH listing when /shop sells for $100")
    }

    @Test
    fun `snapshot and restore preserve learned baselines across restarts`() {
        val original = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val baseline = listOf(
            ah("d-1", Items.DIAMOND, 1, 400.0, "Alice"),
            ah("d-2", Items.DIAMOND, 1, 410.0, "Bob"),
            ah("d-3", Items.DIAMOND, 1, 395.0, "Cara"),
            ah("d-4", Items.DIAMOND, 1, 405.0, "Dan"),
        )
        original.observeAll(baseline, nowTicks = 120L)
        val before = assertNotNull(original.estimate(Items.DIAMOND))
        val snap = original.snapshot()

        val restored = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        restored.restore(snap)
        val after = assertNotNull(restored.estimate(Items.DIAMOND))

        assertEquals(before.median, after.median, 1e-6)
        assertEquals(before.ewma, after.ewma, 1e-6)
        assertEquals(before.distinctSellers, after.distinctSellers)
        assertTrue(after.isConfident)
        assertFalse(restored.observeListing(baseline.first(), nowTicks = 200L), "deduplicates restored listing ids")
        val snipeEcon = simpleEconomy(5_000.0, listOf(ah("d-snipe", Items.DIAMOND, 2, 320.0, "Bargain")))
        val snipes = restored.bestSnipes(snipeEcon, reserveBalance = 500.0)
        assertEquals(1, snipes.size, "immediately snipes after restore with zero cold-start amnesia")
    }

    private fun ah(id: String, item: Item, count: Int, price: Double, seller: String): Listing =
        Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

    private fun simpleEconomy(balance: Double, listings: List<Listing>): Economy = object : Economy {
        override val balance: Double = balance
        override val listings: List<Listing> = listings
    }
}
