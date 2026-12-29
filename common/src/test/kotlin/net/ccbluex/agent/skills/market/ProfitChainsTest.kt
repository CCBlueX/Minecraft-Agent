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
 * Verifies [ProfitChains] multi-hop crafting/smelting optimization, fuel cost accounting, throughput (`$/min`)
 * comparison, finite buy-order depth capping and dynamic strategy pivots under multiplier shifts.
 *
 * @agent gemini-4-neon
 */
class ProfitChainsTest {

    private val ironBlock: Item = Item.of("iron_block")

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    @Test
    fun `evaluates 2-hop kelp to dried kelp block chain and pivots dynamically on multiplier shift`() {
        val quotes = listOf(
            SellQuote(Items.KELP, 8.0, "crops"),
            SellQuote(Items.DRIED_KELP, 12.0, "crops"),
            SellQuote(Items.DRIED_KELP_BLOCK, 350.0, "blocks"),
            SellQuote(Items.BAMBOO, 10.0, "crops"),
            SellQuote(Items.BAMBOO_BLOCK, 20.0, "crops"),
        )
        val coalListing = Listing("shop-coal", TestInventories.stack(Items.COAL, 8), 64.0, ListingSource.SHOP)

        // At 1.0x blocks: fast raw bamboo ($708/min) beats slow-smoked kelp block ($398/min)
        val lowMult = ChainEconomy(
            multipliers = mapOf("blocks" to 1.0, "crops" to 1.0),
            sellQuotes = quotes,
            listings = listOf(coalListing),
        )
        val lowStrategy = assertNotNull(
            ProfitChains.bestStrategy(
                economy = lowMult,
                candidates = listOf(Items.BAMBOO, Items.KELP),
                yieldPerMinute = mapOf(Items.BAMBOO to 72, Items.KELP to 72),
            ),
        )
        assertEquals(Items.BAMBOO, lowStrategy.input, "at 1.0x, fast bamboo beats slow-smoked kelp in $/min")

        // Blocks multiplier shifts to 2.8x -> kelp -> dried_kelp -> dried_kelp_block jumps to $980/block ($1110/min)!
        val highMult = ChainEconomy(
            multipliers = mapOf("blocks" to 2.8, "crops" to 1.0),
            sellQuotes = quotes,
            listings = listOf(coalListing),
        )
        val kelpChain = assertNotNull(ProfitChains.bestChain(highMult, Items.KELP, 36))
        assertEquals(2, kelpChain.steps.size, "selected 2-hop kelp -> dried_kelp -> dried_kelp_block chain")
        assertEquals(Items.DRIED_KELP_BLOCK, kelpChain.output)
        assertEquals(4, kelpChain.economics.outputProduced)
        assertTrue(
            kelpChain.economics.expectedNetProfit > kelpChain.economics.rawAlternative * 4.0,
            "2-hop kelp block chain greatly beats raw kelp: ${kelpChain.economics}",
        )

        val highStrategy = assertNotNull(
            ProfitChains.bestStrategy(
                economy = highMult,
                candidates = listOf(Items.BAMBOO, Items.KELP),
                yieldPerMinute = mapOf(Items.BAMBOO to 72, Items.KELP to 72),
            ),
        )
        assertEquals(Items.DRIED_KELP_BLOCK, highStrategy.output, "pivoted to dried kelp block at 2.8x")
        assertTrue(highStrategy.economics.profitPerMinute > lowStrategy.economics.profitPerMinute)
    }

    @Test
    fun `evaluates raw iron to iron block, sugar cane to paper, and wheat to hay or bread chains`() {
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
        val ironPlan = assertNotNull(ProfitChains.bestChain(economy, Items.RAW_IRON, 18))
        assertEquals(2, ironPlan.steps.size)
        assertEquals(ironBlock, ironPlan.output)
        assertEquals(2, ironPlan.economics.outputProduced)
        assertEquals(880.0, ironPlan.economics.expectedNetProfit, 1e-6)

        val canePlan = assertNotNull(ProfitChains.bestChain(economy, Items.SUGAR_CANE, 24))
        assertEquals(Items.PAPER, canePlan.output)
        assertEquals(24, canePlan.economics.outputProduced)
        assertEquals(384.0, canePlan.economics.expectedNetProfit, 1e-6)

        // 9 wheat -> 3 bread ($135) beats 1 hay block ($100 at 2x)
        val wheatPlan = assertNotNull(ProfitChains.bestChain(economy, Items.WHEAT, 18))
        assertEquals(Items.BREAD, wheatPlan.output)
        assertEquals(6, wheatPlan.economics.outputProduced)
        assertEquals(270.0, wheatPlan.economics.expectedNetProfit, 1e-6)
    }

    @Test
    fun `accounts for finite buy-order depth and fuel costs`() {
        val expensiveCoal = Listing("coal", TestInventories.stack(Items.COAL, 1), 80.0, ListingSource.SHOP)
        val economy = ChainEconomy(
            sellQuotes = listOf(
                SellQuote(Items.KELP, 12.0, "crops"),
                SellQuote(Items.DRIED_KELP, 15.0, "crops"),
            ),
            buyOrders = listOf(
                BuyOrder("ord-paper", Items.PAPER, 40.0, remaining = 6),
            ),
            listings = listOf(expensiveCoal),
        )
        // Fuel cost is $10/item in both furnace and smoker, so $15 dried - $10 = $5 < $12 raw -> keep raw kelp!
        val kelpPlan = assertNotNull(ProfitChains.bestChain(economy, Items.KELP, 16))
        assertTrue(kelpPlan.steps.isEmpty(), "rejects negative-margin smoke chain after fuel cost")

        // Sugar cane -> paper: 12 sugar cane makes 12 paper; only 6 fill the $40 order ($240) and remaining 6 sell at $0
        val partialEconomy = ChainEconomy(
            sellQuotes = listOf(
                SellQuote(Items.SUGAR_CANE, 10.0, "crops"),
                SellQuote(Items.PAPER, 5.0, "crops"),
            ),
            buyOrders = listOf(BuyOrder("ord-paper", Items.PAPER, 40.0, remaining = 6)),
        )
        val paperPlan = assertNotNull(ProfitChains.bestChain(partialEconomy, Items.SUGAR_CANE, 12))
        assertEquals(SaleChannel.BUY_ORDER, paperPlan.economics.channel)
        assertEquals(270.0, paperPlan.economics.expectedNetProfit, 1e-6)
    }

    private class ChainEconomy(
        override val balance: Double = 1000.0,
        private val multipliers: Map<String, Double> = emptyMap(),
        override val sellQuotes: List<SellQuote> = emptyList(),
        override val buyOrders: List<BuyOrder> = emptyList(),
        override val listings: List<Listing> = emptyList(),
    ) : Economy {
        override fun sellMultiplier(category: String): Double = multipliers[category] ?: 1.0
    }
}
