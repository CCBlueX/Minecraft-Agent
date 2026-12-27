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

package net.ccbluex.agent.skills.market

import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.world.item.Items
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies profit decisions over virtual economies: category multipliers, order-book depth limits, raw-versus-processed
 * margin traps, arbitrage flips, buy-versus-mine trade-offs and cash-crop selection.
 *
 * @agent gemini-4-neon
 */
class TradingTest {

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    @Test
    fun `directUnitPrice applies category sell multipliers`() {
        val economy = TestEconomy(
            balance = 1000.0,
            multipliers = mapOf("blocks" to 2.5, "crops" to 1.2),
            sellQuotes = listOf(
                SellQuote(Items.BAMBOO_BLOCK, 40.0, "blocks"),
                SellQuote(Items.SUGAR_CANE, 10.0, "crops"),
            ),
        )
        assertEquals(100.0, Trading.directUnitPrice(economy, Items.BAMBOO_BLOCK))
        assertEquals(12.0, Trading.directUnitPrice(economy, Items.SUGAR_CANE))
        assertEquals(0.0, Trading.directUnitPrice(economy, Items.COBBLESTONE))
    }

    @Test
    fun `processing trap avoids negative kelp margin at low multiplier and flips profitable at high multiplier`() {
        val conversion = Conversion(
            input = Items.DRIED_KELP,
            inputCount = 9,
            output = Items.DRIED_KELP_BLOCK,
            outputCount = 1,
            processingCost = 120.0,
        )
        val quotes = listOf(
            SellQuote(Items.DRIED_KELP, 10.0, "crops"),
            SellQuote(Items.DRIED_KELP_BLOCK, 120.0, "blocks"),
        )
        // At 1.5x blocks multiplier: block pays 180 - 120 cost = 60 net < 9 * 10 = 90 raw -> sell raw!
        val lowMult = TestEconomy(
            balance = 500.0,
            multipliers = mapOf("blocks" to 1.5, "crops" to 1.0),
            sellQuotes = quotes,
            conversions = listOf(conversion),
        )
        val rawPlan = Trading.bestSalePlan(lowMult, Items.DRIED_KELP, 90)
        assertIs<TradePlan.DirectSell>(rawPlan)
        assertEquals(Items.DRIED_KELP, rawPlan.item)
        assertEquals(900.0, rawPlan.expectedRevenue)

        // At 2.8x blocks multiplier: block pays 336 - 120 cost = 216 net > 90 raw -> process into blocks!
        val highMult = TestEconomy(
            balance = 500.0,
            multipliers = mapOf("blocks" to 2.8, "crops" to 1.0),
            sellQuotes = quotes,
            conversions = listOf(conversion),
        )
        val processed = Trading.bestSalePlan(highMult, Items.DRIED_KELP, 90)
        assertIs<TradePlan.ProcessAndSell>(processed)
        assertEquals(10, processed.batches)
        assertEquals(SaleChannel.DIRECT_SELL, processed.channel)
        assertEquals(2160.0, processed.expectedNetProfit, 1e-6)
        assertEquals(900.0, processed.rawAlternative, 1e-6)
    }

    @Test
    fun `bestSalePlan prefers open buy orders over direct sell while ignoring exhausted orders`() {
        val economy = TestEconomy(
            balance = 200.0,
            sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 60.0, "blocks")),
            buyOrders = listOf(
                BuyOrder("empty", Items.BAMBOO_BLOCK, 500.0, remaining = 0),
                BuyOrder("active", Items.BAMBOO_BLOCK, 95.0, remaining = 40),
            ),
        )
        val plan = Trading.bestSalePlan(economy, Items.BAMBOO_BLOCK, 64)
        assertIs<TradePlan.FulfillOrder>(plan)
        assertEquals("active", plan.order.id)
        assertEquals(40, plan.quantity)
        assertEquals(3800.0, plan.expectedRevenue)
        assertEquals(1400.0, plan.marginOverDirect)
    }

    @Test
    fun `bestFlips ranks profitable auction-to-order arbitrage while keeping reserve balance intact`() {
        val economy = TestEconomy(
            balance = 2000.0,
            buyOrders = listOf(
                BuyOrder("kelp-order", Items.DRIED_KELP_BLOCK, 120.0, remaining = 64),
                BuyOrder("bamboo-order", Items.BAMBOO_BLOCK, 80.0, remaining = 32),
            ),
            listings = listOf(
                Listing("cheap-kelp", TestInventories.stack(Items.DRIED_KELP_BLOCK, 16), 1100.0, ListingSource.AUCTION),
                Listing("cheap-bamboo", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 800.0, ListingSource.AUCTION),
                Listing(
                    "too-expensive",
                    TestInventories.stack(Items.DRIED_KELP_BLOCK, 32),
                    1800.0,
                    ListingSource.AUCTION,
                ),
                Listing("no-margin", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 1250.0, ListingSource.SHOP),
            ),
        )
        val flips = Trading.bestFlips(
            economy = economy,
            minMargin = 0.2,
            minProfit = 100.0,
            reserveBalance = 500.0,
        )
        assertEquals(2, flips.size)
        assertEquals("cheap-kelp", flips[0].listing.id)
        assertEquals(820.0, flips[0].expectedProfit)
        assertEquals("cheap-bamboo", flips[1].listing.id)
        assertEquals(480.0, flips[1].expectedProfit)
    }

    @Test
    fun `shouldBuyInsteadOfMine compares purchase price against opportunity cost`() {
        val economy = TestEconomy(
            balance = 5000.0,
            listings = listOf(
                Listing("pick", TestInventories.stack(Items.DIAMOND_PICKAXE, 1), 1500.0, ListingSource.SHOP),
            ),
        )
        // Earning $20/s: 120s of mining costs $2400 > $1500 -> buy!
        val buy = Trading.shouldBuyInsteadOfMine(
            economy = economy,
            match = ItemMatch.of(Items.DIAMOND_PICKAXE),
            miningSeconds = 120.0,
            earningRatePerSecond = 20.0,
            reserveBalance = 1000.0,
        )
        assertNotNull(buy)
        assertEquals("pick", buy.listing.id)

        // Earning $5/s: 120s costs $600 < $1500 -> mine instead!
        val mine = Trading.shouldBuyInsteadOfMine(
            economy = economy,
            match = ItemMatch.of(Items.DIAMOND_PICKAXE),
            miningSeconds = 120.0,
            earningRatePerSecond = 5.0,
            reserveBalance = 1000.0,
        )
        assertNull(mine)
    }

    @Test
    fun `bestCropToFarm tracks active buy orders and multipliers`() {
        val candidates = listOf(Items.BAMBOO, Items.SUGAR_CANE, Items.WHEAT)
        val economy = TestEconomy(
            balance = 1000.0,
            multipliers = mapOf("blocks" to 2.0, "crops" to 1.0),
            sellQuotes = listOf(
                SellQuote(Items.BAMBOO, 2.0, "crops"),
                SellQuote(Items.BAMBOO_BLOCK, 45.0, "blocks"),
                SellQuote(Items.SUGAR_CANE, 8.0, "crops"),
                SellQuote(Items.WHEAT, 5.0, "crops"),
            ),
            conversions = listOf(Conversion(Items.BAMBOO, 9, Items.BAMBOO_BLOCK, 1, 0.0)),
        )
        // Bamboo -> 45*2 / 9 = 10/unit * yield 4 = 40/harvest vs Sugar Cane 8 * 2 = 16/harvest
        val pick = Trading.bestCropToFarm(
            economy = economy,
            candidates = candidates,
            yieldPerHarvest = mapOf(Items.BAMBOO to 4.0, Items.SUGAR_CANE to 2.0, Items.WHEAT to 1.0),
        )
        assertEquals(Items.BAMBOO, pick)
        assertTrue(Trading.bestSalePlan(economy, Items.BAMBOO, 27) is TradePlan.ProcessAndSell)
    }

    @Test
    fun `bestAuctionListing undercuts cheapest auction after tax and rejects when direct sell wins`() {
        val highAh = TestEconomy(
            balance = 500.0,
            sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 50.0, "blocks")),
            listings = listOf(
                Listing("ah-1", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 3200.0, ListingSource.AUCTION),
                Listing("ah-2", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 4000.0, ListingSource.AUCTION),
            ),
        )
        // Market cheapest unit is $200/block -> 16 blocks = $3200; 5% undercut = $3040; after 5% tax = $2888 >> $800 direct
        val plan = assertNotNull(
            Trading.bestAuctionListing(
                economy = highAh,
                item = Items.BAMBOO_BLOCK,
                quantity = 16,
                taxRate = 0.05,
                undercutRatio = 0.05,
                minPremiumOverDirect = 0.25,
            ),
        )
        assertEquals(3040.0, plan.listPrice, 1e-6)
        assertEquals(2888.0, plan.expectedNetRevenue, 1e-6)
        assertEquals(800.0, plan.directAlternative, 1e-6)
        assertEquals(200.0, plan.marketUnitPrice, 1e-6)

        // When direct sell ($190 * 16 = $3040) beats after-tax AH ($2888), reject auction listing
        val highDirect = TestEconomy(
            balance = 500.0,
            sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 190.0, "blocks")),
            listings = highAh.listings,
        )
        assertNull(
            Trading.bestAuctionListing(
                economy = highDirect,
                item = Items.BAMBOO_BLOCK,
                quantity = 16,
                taxRate = 0.05,
                undercutRatio = 0.05,
                minPremiumOverDirect = 0.25,
            ),
        )
    }

    private class TestEconomy(
        override val balance: Double,
        private val multipliers: Map<String, Double> = emptyMap(),
        override val sellQuotes: List<SellQuote> = emptyList(),
        override val buyOrders: List<BuyOrder> = emptyList(),
        override val listings: List<Listing> = emptyList(),
        override val conversions: List<Conversion> = emptyList(),
    ) : Economy {
        override fun sellMultiplier(category: String): Double = multipliers[category] ?: 1.0
    }
}
