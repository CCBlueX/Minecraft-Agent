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
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.ExposureLimits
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
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class MarketFairValueTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `ignores absurd prices of one seller and buys a real bargain`() {
        val tracker = FairValueTracker(
            FairValueOptions(minSamples = 3, minDistinctSellers = 3, minSnipeMargin = 0.20),
        )
        val listings = listOf(
            ah("spoof-1", Items.DIAMOND, 1, 4_000.0, "ScammerOne"),
            ah("spoof-2", Items.DIAMOND, 1, 4_200.0, "ScammerOne"),
            ah("spoof-3", Items.DIAMOND, 1, 4_500.0, "ScammerOne"),
            ah("bait-1", Items.DIAMOND, 1, 850.0, "ScammerOne"),
            ah("honest-1", Items.DIAMOND, 4, 1_560.0, "TraderA"),
            ah("honest-2", Items.DIAMOND, 4, 1_600.0, "TraderB"),
            ah("honest-3", Items.DIAMOND, 4, 1_640.0, "TraderC"),
            ah("honest-4", Items.DIAMOND, 4, 1_680.0, "TraderD"),
            ah("snipe-1", Items.DIAMOND, 4, 640.0, "Mispricer"),
        )
        val econ = simpleEconomy(balance = 5_000.0, listings = listings)
        val options = EconomyOptions(
            reserveBalance = 500.0,
            auctionTaxRate = 0.05,
            auctionUndercutRatio = 0.05,
            exposure = ExposureLimits.UNLIMITED,
        )
        val snipes = tracker.snipes(econ, options)

        val est = assertNotNull(tracker.estimate(Items.DIAMOND))
        assertTrue(est.isConfident, "4 honest sellers + mispricer + scammer reaches confidence")
        assertTrue(est.fairValue in 380.0..430.0, "fair value resisted 10x spoof spikes: ${est.fairValue}")
        assertTrue(tracker.isOverpriced(listings[0], FairValueOptions().maxSpikeRatio), "ten times the fair value")
        assertTrue(tracker.isOverpriced(listings[3], 1.25), "overpriced bait flagged")
        assertEquals(1, snipes.size, "only genuine underpriced listing selected: $snipes")
        assertEquals("snipe-1", snipes.single().listing.id)
        assertTrue(snipes.single().expectedProfit >= 700.0, "net profit reflects AH tax & undercut")
        assertTrue(tracker.rejectedBaits >= 4, "spoof & bait listings counted (${tracker.rejectedBaits})")
    }

    @Test
    fun `buys nothing in a market that one seller made up`() {
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val trapListings = listOf(
            ah("trap-anchor-1", Items.EMERALD, 1, 10_000.0, "WashTrader"),
            ah("trap-anchor-2", Items.EMERALD, 1, 9_800.0, "WashTrader"),
            ah("trap-anchor-3", Items.EMERALD, 1, 10_200.0, "WashTrader"),
            ah("trap-anchor-4", Items.EMERALD, 1, 9_900.0, "WashTrader"),
            ah("trap-bait", Items.EMERALD, 1, 2_500.0, "WashTrader"),
        )
        val econ = simpleEconomy(balance = 20_000.0, listings = trapListings)
        val snipes = tracker.snipes(econ, unlimited(reserve = 500.0))

        val est = assertNotNull(tracker.estimate(Items.EMERALD))
        assertEquals(1, est.distinctSellers, "same seller collapsed to 1 distinct seller")
        assertFalse(est.isConfident, "single-seller wash trap never achieves confidence")
        assertTrue(snipes.isEmpty(), "zero snipes against single-seller wash trap")
        assertTrue(tracker.rejectedBaits >= 1, "trap recorded as rejected bait")
    }

    @Test
    fun `never pays an auction more than the shop asks`() {
        val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val listings = listOf(
            Listing("shop-pearl", TestInventories.stack(Items.ENDER_PEARL, 1), 100.0, ListingSource.SHOP),
            ah("p-1", Items.ENDER_PEARL, 1, 400.0, "Seller1"),
            ah("p-2", Items.ENDER_PEARL, 1, 410.0, "Seller2"),
            ah("p-3", Items.ENDER_PEARL, 1, 420.0, "Seller3"),
            ah("p-fake-deal", Items.ENDER_PEARL, 1, 150.0, "Seller4"),
        )
        val econ = simpleEconomy(balance = 5_000.0, listings = listings)
        val snipes = tracker.snipes(econ, unlimited(reserve = 100.0).copy(minProfit = 20.0))
        assertTrue(snipes.isEmpty(), "never snipe $150 AH listing when /shop sells for $100")
    }

    @Test
    fun `still knows the prices after a restart`() {
        val original = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        val baseline = listOf(
            ah("d-1", Items.DIAMOND, 1, 400.0, "Alice"),
            ah("d-2", Items.DIAMOND, 1, 410.0, "Bob"),
            ah("d-3", Items.DIAMOND, 1, 395.0, "Cara"),
            ah("d-4", Items.DIAMOND, 1, 405.0, "Dan"),
        )
        original.observe(baseline, nowTicks = 120L)
        val before = assertNotNull(original.estimate(Items.DIAMOND))
        val snap = original.snapshot()

        val restored = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        restored.restore(snap)
        val after = assertNotNull(restored.estimate(Items.DIAMOND))

        assertEquals(before.median, after.median, 1e-6)
        assertEquals(before.ewma, after.ewma, 1e-6)
        assertEquals(before.distinctSellers, after.distinctSellers)
        assertTrue(after.isConfident)
        assertEquals(0, restored.observe(baseline.take(1), nowTicks = 200L), "a listing seen before the restart")
        val snipeEcon = simpleEconomy(5_000.0, listOf(ah("d-snipe", Items.DIAMOND, 2, 320.0, "Bargain")))
        val snipes = restored.snipes(snipeEcon, unlimited(reserve = 500.0))
        assertEquals(1, snipes.size, "buys at once")
    }

    private fun unlimited(reserve: Double) =
        EconomyOptions(reserveBalance = reserve, exposure = ExposureLimits.UNLIMITED)

    private fun ah(id: String, item: Item, count: Int, price: Double, seller: String): Listing =
        Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

    private fun simpleEconomy(balance: Double, listings: List<Listing>): Economy = object : Economy {
        override val balance: Double = balance
        override val listings: List<Listing> = listings
    }
}
