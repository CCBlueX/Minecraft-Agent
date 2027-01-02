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

import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class ProfitChainsTest {

    private val ironBlock: Item = Item.of("iron_block")

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    @Test
    fun `smokes and packs kelp only while the blocks pay more than fast bamboo`() {
        val quotes = listOf(
            SellQuote(Items.KELP, 8.0, "crops"),
            SellQuote(Items.DRIED_KELP, 12.0, "crops"),
            SellQuote(Items.DRIED_KELP_BLOCK, 350.0, "blocks"),
            SellQuote(Items.BAMBOO, 10.0, "crops"),
            SellQuote(Items.BAMBOO_BLOCK, 20.0, "crops"),
        )
        val coal = Listing("shop-coal", TestInventories.stack(Items.COAL, 8), 64.0, ListingSource.SHOP)
        val plain = ChainEconomy(sellQuotes = quotes, listings = listOf(coal))
        val boosted = ChainEconomy(multipliers = mapOf("blocks" to 2.8), sellQuotes = quotes, listings = listOf(coal))

        val kelp = assertNotNull(ProfitChains.bestChain(boosted, Items.KELP, 36))
        assertEquals(listOf(Items.DRIED_KELP, Items.DRIED_KELP_BLOCK), kelp.steps.map { it.conversion.output })
        assertEquals(Items.DRIED_KELP_BLOCK, kelp.output)
        assertEquals(4, kelp.produced)
        assertTrue(kelp.netProfit > Trading.instantSale(boosted, Items.KELP, 36).revenue * 4.0, "$kelp")

        val before = bestHarvest(plain)
        val after = bestHarvest(boosted)
        assertEquals(Items.BAMBOO, before.input)
        assertEquals(Items.DRIED_KELP_BLOCK, after.output)
        assertTrue(profitPerMinuteOfFarming(after) > profitPerMinuteOfFarming(before))
    }

    private fun bestHarvest(economy: Economy): ChainPlan = listOf(Items.BAMBOO, Items.KELP)
        .mapNotNull { ProfitChains.bestChain(economy, it, 72) }
        .maxBy(::profitPerMinuteOfFarming)

    private fun profitPerMinuteOfFarming(plan: ChainPlan): Double =
        plan.netProfit * TICKS_PER_MINUTE / (TICKS_PER_MINUTE + plan.ticks)

    @Test
    fun `finds the best product of iron, sugar cane and wheat`() {
        val economy = ChainEconomy(
            multipliers = mapOf("blocks" to 2.0, "crops" to 1.0),
            sellQuotes = listOf(
                SellQuote(Items.RAW_IRON, 15.0, "ores"),
                SellQuote(Items.IRON_INGOT, 30.0, "ores"),
                SellQuote(ironBlock, 220.0, "blocks"),
                SellQuote(Items.SUGAR_CANE, 8.0, "crops"),
                SellQuote(Items.PAPER, 16.0, "crops"),
                SellQuote(Items.WHEAT, 6.0, "crops"),
                SellQuote(Items.HAY_BLOCK, 50.0, "blocks"),
                SellQuote(Items.BREAD, 45.0, "crops"),
            ),
        )
        val iron = assertNotNull(ProfitChains.bestChain(economy, Items.RAW_IRON, 18))
        assertEquals(2, iron.steps.size)
        assertEquals(ironBlock, iron.output)
        assertEquals(2, iron.produced)
        assertEquals(880.0, iron.netProfit, 1e-6)

        val cane = assertNotNull(ProfitChains.bestChain(economy, Items.SUGAR_CANE, 24))
        assertEquals(Items.PAPER, cane.output)
        assertEquals(24, cane.produced)
        assertEquals(384.0, cane.netProfit, 1e-6)

        val wheat = assertNotNull(ProfitChains.bestChain(economy, Items.WHEAT, 18))
        assertEquals(Items.BREAD, wheat.output)
        assertEquals(6, wheat.produced)
        assertEquals(270.0, wheat.netProfit, 1e-6)
    }

    @Test
    fun `sells kelp raw when the fuel costs more than smoking earns`() {
        val economy = ChainEconomy(
            sellQuotes = listOf(
                SellQuote(Items.KELP, 12.0, "crops"),
                SellQuote(Items.DRIED_KELP, 15.0, "crops"),
            ),
            listings = listOf(Listing("coal", TestInventories.stack(Items.COAL, 1), 80.0, ListingSource.SHOP)),
        )
        val kelp = assertNotNull(ProfitChains.bestChain(economy, Items.KELP, 16))
        assertTrue(kelp.steps.isEmpty(), "$kelp")
        assertEquals(192.0, kelp.netProfit, 1e-6)
    }

    @Test
    fun `sells to an order only what it still wants`() {
        val economy = ChainEconomy(
            sellQuotes = listOf(
                SellQuote(Items.SUGAR_CANE, 10.0, "crops"),
                SellQuote(Items.PAPER, 5.0, "crops"),
            ),
            buyOrders = listOf(BuyOrder("ord-paper", Items.PAPER, 40.0, remaining = 6)),
        )
        val paper = assertNotNull(ProfitChains.bestChain(economy, Items.SUGAR_CANE, 12))
        assertEquals(SaleChannel.BUY_ORDER, paper.sale.channel)
        assertEquals(270.0, paper.netProfit, 1e-6)
    }

    @Test
    fun `counts whole input batches in a two step chain without zero consumption`() {
        val steps = listOf(
            ConversionStep(Conversion(Items.HAY_BLOCK, 1, Items.WHEAT, 9)),
            ConversionStep(Conversion(Items.WHEAT, 5, Items.BREAD, 1)),
        )
        val losing = ChainEconomy(
            sellQuotes = listOf(
                SellQuote(Items.HAY_BLOCK, 100.0, "blocks"),
                SellQuote(Items.BREAD, 50.0, "crops"),
            ),
            listings = listOf(
                Listing("hay-1", TestInventories.stack(Items.HAY_BLOCK, 1), 100.0, ListingSource.AUCTION, seller = "A"),
            ),
        )
        val bestLosing = assertNotNull(ProfitChains.bestChain(losing, Items.HAY_BLOCK, 1, steps))
        assertTrue(bestLosing.steps.isEmpty(), "converted at a loss because consumed was ${bestLosing.consumed}")
        assertEquals(1, bestLosing.consumed)

        val options = EconomyOptions(reserveBalance = 0.0, minProfit = 10.0, minMargin = 0.1)
        assertTrue(Arbitrage.find(losing, options, steps).isEmpty(), "invented profit from an unconsumed input")

        val winning = ChainEconomy(
            sellQuotes = listOf(
                SellQuote(Items.HAY_BLOCK, 100.0, "blocks"),
                SellQuote(Items.BREAD, 200.0, "crops"),
            ),
        )
        val bestWinning = assertNotNull(ProfitChains.bestChain(winning, Items.HAY_BLOCK, 1, steps))
        assertEquals(2, bestWinning.steps.size)
        assertEquals(1, bestWinning.consumed)

        val probeEconomy = ChainEconomy(
            balance = 5_000.0,
            sellQuotes = listOf(
                SellQuote(Items.HAY_BLOCK, 1.0, "blocks"),
                SellQuote(Items.BREAD, 100.0, "crops"),
            ),
            conversions = listOf(
                Conversion(Items.HAY_BLOCK, 36, Items.WHEAT, 9),
                Conversion(Items.WHEAT, 4, Items.BREAD, 1),
            ),
        )
        val book = AuctionBook(EconomyOptions(reserveBalance = 0.0, minOrderMargin = 0.5))
        val order = assertNotNull(book.proposeOrder(probeEconomy, listOf(Items.HAY_BLOCK)))
        assertEquals(36, order.quantity)
        assertTrue(order.expectedProfit.isFinite() && order.expectedProfit > 0.0, "$order")
    }

    private class ChainEconomy(
        override val balance: Double = 1000.0,
        private val multipliers: Map<String, Double> = emptyMap(),
        override val sellQuotes: List<SellQuote> = emptyList(),
        override val buyOrders: List<BuyOrder> = emptyList(),
        override val listings: List<Listing> = emptyList(),
        override val conversions: List<Conversion> = emptyList(),
    ) : Economy {
        override fun sellMultiplier(category: String): Double = multipliers[category] ?: 1.0
    }
}
