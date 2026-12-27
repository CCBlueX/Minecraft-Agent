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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies [AuctionBook] slot enforcement, realized sale slot freeing, undercut and expiry repricing with direct-sell
 * floor protection, multi-trip partial buy-order tracking and processing-arbitrage raw-input order proposals.
 *
 * @agent gemini-4-neon
 */
class AuctionBookTest {

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    @Test
    fun `enforces max auction slots and frees slot while crediting realized profit on sale`() {
        val book = AuctionBook(maxAuctionSlots = 2, defaultTtlTicks = 1000L, ownerName = "TraderBot")
        val first = assertNotNull(book.recordListed(Items.DRIED_KELP_BLOCK, 16, 1600.0, nowTicks = 10L))
        val second = assertNotNull(book.recordListed(Items.BAMBOO_BLOCK, 16, 1200.0, nowTicks = 20L))
        assertFalse(book.hasFreeSlot)
        assertNull(book.recordListed(Items.PAPER, 32, 800.0, nowTicks = 30L))

        val sold = assertNotNull(book.recordSale(amount = 1520.0, channel = "auction", taxRate = 0.05))
        assertEquals(first.listingId, sold.listingId)
        assertEquals(AuctionStatus.SOLD, sold.status)
        assertTrue(book.hasFreeSlot)
        assertEquals(1, book.activeCount)
        assertEquals(1520.0, book.realizedProfit, 1e-6)
        assertEquals(1, book.totalSales)
        assertEquals(listOf(second.listingId), book.activeListings.map { it.listingId })

        val reused = assertNotNull(book.recordListed(Items.PAPER, 32, 800.0, nowTicks = 40L))
        assertEquals(2, book.activeCount)
        assertEquals(Items.PAPER, reused.item)
    }

    @Test
    fun `detects undercut listings above floor, ignores own listings and reclaims at direct sell floor`() {
        val book = AuctionBook(maxAuctionSlots = 5, defaultTtlTicks = 500L, ownerName = "TraderBot")
        val active = assertNotNull(book.recordListed(Items.DRIED_KELP_BLOCK, 16, 1600.0, nowTicks = 0L))

        val ownOnly = testEconomy(
            listings = listOf(
                Listing(
                    id = "ah-self",
                    stack = TestInventories.stack(Items.DRIED_KELP_BLOCK, 16),
                    price = 1500.0,
                    source = ListingSource.AUCTION,
                    seller = "TraderBot",
                ),
            ),
            sellQuotes = listOf(SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")),
        )
        assertTrue(book.evaluateRepricing(ownOnly, nowTicks = 50L).isEmpty(), "must ignore own listing")

        val undercutEconomy = testEconomy(
            listings = listOf(
                Listing(
                    id = "ah-rival",
                    stack = TestInventories.stack(Items.DRIED_KELP_BLOCK, 16),
                    price = 1400.0,
                    source = ListingSource.AUCTION,
                    seller = "RivalSeller",
                ),
            ),
            sellQuotes = listOf(SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")),
        )
        val reprice = assertIs<AuctionAction.Reprice>(
            book.evaluateRepricing(undercutEconomy, nowTicks = 60L, taxRate = 0.05, undercutRatio = 0.05).single(),
        )
        assertEquals(RepriceReason.UNDERCUT, reprice.reason)
        assertEquals(1330.0, reprice.newPrice, 1e-6)
        assertNotNull(book.markRepriced(active.listingId, reprice.newPrice, nowTicks = 70L))
        assertEquals(1, book.totalReprices)

        val crashEconomy = testEconomy(
            listings = listOf(
                Listing(
                    id = "ah-crash",
                    stack = TestInventories.stack(Items.DRIED_KELP_BLOCK, 16),
                    price = 900.0,
                    source = ListingSource.AUCTION,
                    seller = "DumpSeller",
                ),
            ),
            sellQuotes = listOf(SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")),
        )
        val reclaim = assertIs<AuctionAction.ReclaimToFloor>(
            book.evaluateRepricing(crashEconomy, nowTicks = 80L, taxRate = 0.05, undercutRatio = 0.05).single(),
        )
        assertEquals(960.0, reclaim.floorRevenue, 1e-6)
        assertEquals(RepriceReason.UNDERCUT, reclaim.reason)
    }

    @Test
    fun `flags expired listings after ttl or server expiry notice`() {
        val book = AuctionBook(maxAuctionSlots = 3, defaultTtlTicks = 200L, ownerName = "TraderBot")
        book.recordListed(Items.BAMBOO_BLOCK, 16, 1000.0, nowTicks = 10L)
        val economy = testEconomy(sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 30.0, "blocks")))

        assertTrue(book.evaluateRepricing(economy, nowTicks = 100L).isEmpty())
        val expiredByTtl = assertIs<AuctionAction.Reprice>(book.evaluateRepricing(economy, nowTicks = 250L).single())
        assertEquals(RepriceReason.EXPIRED, expiredByTtl.reason)
        assertEquals(950.0, expiredByTtl.newPrice, 1e-6)

        book.markOldestExpired()
        val expiredByEvent = assertIs<AuctionAction.Reprice>(book.evaluateRepricing(economy, nowTicks = 50L).single())
        assertEquals(RepriceReason.EXPIRED, expiredByEvent.reason)
    }

    @Test
    fun `tracks multi-trip partial buy-order fills cleanly without over-withdrawing`() {
        val book = AuctionBook()
        val order = BuyOrder("ord-bulk", Items.DRIED_KELP_BLOCK, unitPrice = 240.0, remaining = 192)
        book.trackOrder(order)

        assertEquals(64, book.nextTripQuantity(order, carryCapacity = 64))
        val trip1 = book.recordOrderDelivery(order, 64)
        assertEquals(128, trip1.remaining)
        assertFalse(trip1.isComplete)

        assertEquals(64, book.nextTripQuantity(order, carryCapacity = 64))
        val trip2 = book.recordOrderDelivery(order, 64)
        assertEquals(64, trip2.remaining)

        assertEquals(64, book.nextTripQuantity(order, carryCapacity = 128))
        val trip3 = book.recordOrderDelivery(order, 64)
        assertEquals(0, trip3.remaining)
        assertTrue(trip3.isComplete)
        assertEquals(0, book.remainingFor(order), "completed order must stay 0 against stale BuyOrder snapshot")
        assertEquals(0, book.nextTripQuantity(order, carryCapacity = 64))
        assertTrue(book.activeOrders.isEmpty())
        assertTrue(book.activeIncompleteOrders().isEmpty())
    }

    @Test
    fun `proposes raw-input buy orders when ProfitChains finds high-margin processing arbitrage`() {
        val book = AuctionBook()
        val economy = testEconomy(
            balance = 4000.0,
            multipliers = mapOf("blocks" to 2.8, "crops" to 1.0),
            sellQuotes = listOf(
                SellQuote(Items.KELP, 8.0, "crops"),
                SellQuote(Items.DRIED_KELP_BLOCK, 140.0, "blocks"),
            ),
        )
        val proposal = assertNotNull(
            book.proposeInputBuyOrder(
                economy = economy,
                candidates = listOf(Items.KELP, Items.SUGAR_CANE),
                reserveBalance = 500.0,
                minMargin = 0.5,
            ),
        )
        assertEquals(Items.KELP, proposal.inputItem)
        assertEquals(Items.DRIED_KELP_BLOCK, proposal.outputItem)
        assertTrue(proposal.margin >= 0.5, "expected >= 50% margin, got ${proposal.margin}")
        assertTrue(proposal.expectedNetProfit > 0.0)
        assertTrue(proposal.quantity * proposal.bidUnitPrice <= 3500.0)

        book.recordPostedOrder(proposal)
        assertNull(
            book.proposeInputBuyOrder(
                economy = economy,
                candidates = listOf(Items.KELP),
                reserveBalance = 500.0,
                minMargin = 0.5,
            ),
            "must not duplicate already posted raw-input order",
        )
    }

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
}
