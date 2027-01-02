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
import net.ccbluex.agent.world.item.Items
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class AuctionBookTest {

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    @Test
    fun `a sale frees its slot and counts as profit`() {
        val book = AuctionBook(EconomyOptions(auctionSlots = 2), "TraderBot")
        val first = book.list(Items.DRIED_KELP_BLOCK, 16, 1600.0, nowTicks = 10L)
        assertTrue(book.hasFreeSlot)
        val second = book.list(Items.BAMBOO_BLOCK, 16, 1200.0, nowTicks = 20L)
        assertFalse(book.hasFreeSlot)

        assertEquals(first, book.sold(1520.0))
        assertTrue(book.hasFreeSlot)
        assertEquals(listOf(second), book.auctions)
        assertEquals(1520.0, book.profit, 1e-6)
        assertEquals(1, book.sales)

        val reused = book.list(Items.PAPER, 32, 800.0, nowTicks = 40L)
        assertEquals(listOf(second, reused), book.auctions)
        assertFalse(book.hasFreeSlot)
    }

    @Test
    fun `follows a rival down to what the server pays and never undercuts itself`() {
        val book = AuctionBook(EconomyOptions(listingTtlTicks = 500L), "TraderBot")
        val listed = book.list(Items.DRIED_KELP_BLOCK, 16, 1600.0, nowTicks = 0L)
        assertTrue(book.repricings(kelpBlockAuction(1500.0, "TraderBot"), nowTicks = 50L).isEmpty())

        val undercut = book.repricings(kelpBlockAuction(1400.0, "RivalSeller"), nowTicks = 60L).single()
        assertEquals(listed, undercut.auction)
        assertFalse(undercut.isExpired)
        assertEquals(1330.0, assertNotNull(undercut.newPrice), 1e-6)
        book.remove(undercut.auction)
        val relisted = book.list(Items.DRIED_KELP_BLOCK, 16, 1330.0, nowTicks = 70L)

        val crash = kelpBlockAuction(900.0, "DumpSeller")
        assertEquals(960.0, Trading.instantSale(crash, Items.DRIED_KELP_BLOCK, 16).revenue, 1e-6)
        assertEquals(listOf(Repricing(relisted, null, isExpired = false)), book.repricings(crash, nowTicks = 80L))
    }

    @Test
    fun `an auction runs out after its time or when the server says so`() {
        val economy = testEconomy(sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 30.0, "blocks")))
        val book = AuctionBook(EconomyOptions(listingTtlTicks = 200L), "TraderBot")
        book.list(Items.BAMBOO_BLOCK, 16, 1000.0, nowTicks = 10L)

        assertTrue(book.repricings(economy, nowTicks = 100L).isEmpty())
        val late = book.repricings(economy, nowTicks = 250L).single()
        assertTrue(late.isExpired)
        assertEquals(950.0, assertNotNull(late.newPrice), 1e-6)

        book.expireOldest()
        assertTrue(book.repricings(economy, nowTicks = 50L).single().isExpired)
    }

    @Test
    fun `counts what an order still wants over several deliveries`() {
        val book = AuctionBook()
        val order = BuyOrder("ord-bulk", Items.DRIED_KELP_BLOCK, unitPrice = 240.0, remaining = 192)
        assertEquals(192, book.remaining(order))
        for (left in listOf(128, 64, 0)) {
            book.delivered(order, 64)
            assertEquals(left, book.remaining(order))
        }
        book.delivered(order, 64)
        assertEquals(0, book.remaining(order))
        assertEquals(40, book.remaining(BuyOrder("other", Items.DRIED_KELP_BLOCK, unitPrice = 240.0, remaining = 40)))
    }

    @Test
    fun `offers to buy what sells for far more once processed`() {
        val book = AuctionBook(EconomyOptions(reserveBalance = 500.0, minOrderMargin = 0.5))
        val economy = testEconomy(
            balance = 4000.0,
            multipliers = mapOf("blocks" to 2.8, "crops" to 1.0),
            sellQuotes = listOf(
                SellQuote(Items.KELP, 8.0, "crops"),
                SellQuote(Items.DRIED_KELP_BLOCK, 140.0, "blocks"),
            ),
        )
        val order = assertNotNull(book.proposeOrder(economy, listOf(Items.KELP, Items.SUGAR_CANE)))
        val cost = order.quantity * order.unitPrice
        assertEquals(Items.KELP, order.input)
        assertEquals(Items.DRIED_KELP_BLOCK, order.output)
        assertTrue(order.expectedProfit > 0.0 && order.expectedProfit >= cost * 0.5, "$order")
        assertTrue(cost <= 3500.0, "$order")

        book.post(order)
        assertEquals(mapOf(Items.KELP to cost), book.committed)
        assertNull(book.proposeOrder(economy, listOf(Items.KELP)))
        book.claim(order)
        assertEquals(order, book.proposeOrder(economy, listOf(Items.KELP)))
    }

    private fun kelpBlockAuction(price: Double, seller: String): Economy = testEconomy(
        listings = listOf(
            Listing(
                id = "ah-1",
                stack = TestInventories.stack(Items.DRIED_KELP_BLOCK, 16),
                price = price,
                source = ListingSource.AUCTION,
                seller = seller,
            ),
        ),
        sellQuotes = listOf(SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")),
    )

    private fun testEconomy(
        balance: Double = 2000.0,
        multipliers: Map<String, Double> = emptyMap(),
        listings: List<Listing> = emptyList(),
        buyOrders: List<BuyOrder> = emptyList(),
        sellQuotes: List<SellQuote> = emptyList(),
    ): Economy = object : Economy {
        override val balance: Double = balance
        override fun sellMultiplier(category: String): Double = multipliers[category] ?: 1.0
        override val listings: List<Listing> = listings
        override val buyOrders: List<BuyOrder> = buyOrders
        override val sellQuotes: List<SellQuote> = sellQuotes
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `an auction the server expired stays expired when a rival is cheaper`() {
        val book = AuctionBook(EconomyOptions(listingTtlTicks = 500L), "TraderBot")
        book.list(Items.DRIED_KELP_BLOCK, 16, 1600.0, nowTicks = 0L)
        book.expireOldest()
        assertTrue(book.repricings(kelpBlockAuction(1400.0, "RivalSeller"), nowTicks = 60L).single().isExpired)
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `an auction past our own guess is still open when a rival undercut it`() {
        val book = AuctionBook(EconomyOptions(listingTtlTicks = 500L), "TraderBot")
        book.list(Items.DRIED_KELP_BLOCK, 16, 1600.0, nowTicks = 0L)
        assertFalse(book.repricings(kelpBlockAuction(1400.0, "RivalSeller"), nowTicks = 600L).single().isExpired)
    }
}
