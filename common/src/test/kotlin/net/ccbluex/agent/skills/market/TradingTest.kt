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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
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
    fun `packs dried kelp only when the blocks pay more than their cost`() {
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
        val low = TestEconomy(
            balance = 500.0,
            multipliers = mapOf("blocks" to 1.5, "crops" to 1.0),
            sellQuotes = quotes,
            conversions = listOf(conversion),
        )
        val raw = assertNotNull(ProfitChains.bestChain(low, Items.DRIED_KELP, 90))
        assertTrue(raw.steps.isEmpty())
        assertEquals(Items.DRIED_KELP, raw.output)
        assertEquals(SaleChannel.DIRECT_SELL, raw.sale.channel)
        assertEquals(900.0, raw.netProfit, 1e-6)

        val high = TestEconomy(
            balance = 500.0,
            multipliers = mapOf("blocks" to 2.8, "crops" to 1.0),
            sellQuotes = quotes,
            conversions = listOf(conversion),
        )
        val processed = assertNotNull(ProfitChains.bestChain(high, Items.DRIED_KELP, 90))
        assertEquals(listOf(conversion), processed.steps.map { it.conversion })
        assertEquals(10, processed.produced)
        assertEquals(SaleChannel.DIRECT_SELL, processed.sale.channel)
        assertEquals(2160.0, processed.netProfit, 1e-6)
        assertEquals(900.0, Trading.instantSale(high, Items.DRIED_KELP, processed.consumed).revenue, 1e-6)
    }

    @Test
    fun `sells to the best open order first and the rest to the server`() {
        val economy = TestEconomy(
            balance = 200.0,
            sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 60.0, "blocks")),
            buyOrders = listOf(
                BuyOrder("empty", Items.BAMBOO_BLOCK, 500.0, remaining = 0),
                BuyOrder("active", Items.BAMBOO_BLOCK, 95.0, remaining = 40),
            ),
        )
        val sale = Trading.instantSale(economy, Items.BAMBOO_BLOCK, 64)
        assertEquals(SaleChannel.BUY_ORDER, sale.channel)
        assertEquals("active", sale.order?.id)
        assertEquals(3800.0 + 24 * 60.0, sale.revenue)
        assertEquals(1400.0, sale.revenue - 64 * Trading.directUnitPrice(economy, Items.BAMBOO_BLOCK))
    }

    @Test
    fun `finds listings that an open order pays more for and keeps the reserve`() {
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
        val options = EconomyOptions(reserveBalance = 500.0, minMargin = 0.2, minProfit = 100.0)
        val flips = Arbitrage.find(economy, options, steps = emptyList())
        assertEquals(listOf("cheap-kelp", "cheap-bamboo"), flips.map { it.listing.id })
        assertEquals(listOf(820.0, 480.0), flips.map { it.netProfit })
        assertTrue(flips.all { it.plan.steps.isEmpty() && it.plan.sale.channel == SaleChannel.BUY_ORDER })
    }

    @Test
    fun `buys the cheapest match that leaves the reserve alone`() {
        val economy = TestEconomy(
            balance = 2500.0,
            listings = listOf(
                Listing("dear", TestInventories.stack(Items.DIAMOND_PICKAXE, 1), 1700.0, ListingSource.AUCTION),
                Listing("pick", TestInventories.stack(Items.DIAMOND_PICKAXE, 1), 1500.0, ListingSource.SHOP),
                Listing("sword", TestInventories.stack(Items.DIAMOND_SWORD, 1), 10.0, ListingSource.SHOP),
            ),
        )
        val pickaxe = ItemMatch.of(Items.DIAMOND_PICKAXE)
        assertEquals("pick", Trading.bestPurchase(economy, pickaxe, reserveBalance = 1000.0)?.id)
        assertNull(Trading.bestPurchase(economy, pickaxe, reserveBalance = 1001.0))
    }

    @Test
    fun `a crop is worth what its best product sells for`() {
        val yields = mapOf(Items.BAMBOO to 4.0, Items.SUGAR_CANE to 2.0, Items.WHEAT to 1.0)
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
        val harvests = yields.mapValues { (crop, count) ->
            val plan = assertNotNull(ProfitChains.bestChain(economy, crop, 27))
            plan.netProfit / plan.consumed * count
        }
        assertEquals(Items.BAMBOO, harvests.maxBy { it.value }.key)
        assertEquals(40.0, harvests.getValue(Items.BAMBOO), 1e-6)
        assertEquals(16.0, harvests.getValue(Items.SUGAR_CANE), 1e-6)
        assertEquals(1, ProfitChains.bestChain(economy, Items.BAMBOO, 27)?.steps?.size)
    }

    @Test
    fun `undercuts the cheapest auction unless selling at once pays more after tax`() {
        val highAh = TestEconomy(
            balance = 500.0,
            sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 50.0, "blocks")),
            listings = listOf(
                Listing("ah-1", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 3200.0, ListingSource.AUCTION),
                Listing("ah-2", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 4000.0, ListingSource.AUCTION),
            ),
        )
        val options = EconomyOptions(auctionTaxRate = 0.05, auctionUndercutRatio = 0.05, minAuctionPremium = 0.25)
        val sale = assertNotNull(Trading.auctionSale(highAh, Items.BAMBOO_BLOCK, 16, options))
        assertEquals(SaleChannel.AUCTION_HOUSE, sale.channel)
        assertEquals(3040.0, assertNotNull(sale.listPrice), 1e-6)
        assertEquals(2888.0, sale.revenue, 1e-6)
        assertEquals(800.0, Trading.instantSale(highAh, Items.BAMBOO_BLOCK, 16).revenue, 1e-6)
        assertEquals(200.0, highAh.cheapestAuction(Items.BAMBOO_BLOCK)?.unitPrice)

        val highDirect = TestEconomy(
            balance = 500.0,
            sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 190.0, "blocks")),
            listings = highAh.listings,
        )
        assertNull(Trading.auctionSale(highDirect, Items.BAMBOO_BLOCK, 16, options))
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
