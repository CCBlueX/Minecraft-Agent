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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.item.Items

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpAuctionTest {

    private class Profit(val server: MockSmpServer, val smp: Smp) {
        val revenue = server.auctionRevenue + server.sellRevenue
        val perMinute = revenue / (server.ticksElapsed / 1200.0)
    }

    @Test
    fun `lists below its rivals again and sells to the server when they ask for less`() {
        val idle = auctionAgainstRivals(canReprice = false)
        val active = auctionAgainstRivals(canReprice = true)

        assertEquals(0.0, idle.server.auctionRevenue, 1e-6, "an undercut auction sold")
        assertTrue(active.smp.done("RepricingAuction") >= 2, "has to list again and to take a stack back")
        assertTrue(active.smp.auctions.sales >= 2, "sold ${active.smp.auctions.sales} stacks in its only slot")
        assertTrue(active.smp.auctions.profit >= 10_000.0, "earned ${active.smp.auctions.profit}")
        assertTrue(active.server.sellRevenue >= SERVER_PRICE, "sold for ${active.server.sellRevenue} to the server")
        assertTrue(active.smp.done("PostingOrder") >= 1)
        assertTrue(active.server.market.postedOrdersLog.isNotEmpty())
        assertTrue(
            active.server.auctionSalesLog.all { (_, price) -> price > SERVER_PRICE },
            "auctioned below what the server pays: ${active.server.auctionSalesLog}",
        )
        assertTrue(active.revenue >= idle.revenue * 2.0, "${active.revenue} against ${idle.revenue}")
        assertTrue(active.perMinute >= idle.perMinute * 2.0, "${active.perMinute} against ${idle.perMinute}")
    }

    private fun auctionAgainstRivals(canReprice: Boolean): Profit {
        val server = MockSmpServer(startingBalance = 3000.0).livingAt(HOME)
        server.multipliers["blocks"] = 1.0
        server.market.instantAuctionSell = false
        server.market.ownAuctionBuyDelayTicks = 12
        server.sellQuotes += listOf(
            SellQuote(Items.DRIED_KELP_BLOCK, SERVER_PRICE / 64, "blocks"),
            SellQuote(Items.SUGAR_CANE, 5.0, "crops"),
            SellQuote(Items.PAPER, 14.0, "default"),
        )
        server.listings += auction("first", Items.DRIED_KELP_BLOCK, 64, 8000.0, "RivalOne")
        for (slot in 0 until 3) server.mcPlayer.inventory.setItem(slot, mcStack(Items.DRIED_KELP_BLOCK, 64))
        val smp = auctioneer(server, canReprice)

        server.runFor(smp, 8)
        server.listings += auction("lower", Items.DRIED_KELP_BLOCK, 64, 6400.0, "RivalTwo")
        for (tick in 0 until 100) {
            server.runFor(smp, 1)
            if (canReprice && smp.auctions.sales >= 2 && smp.auctions.auctions.size == 1) break
        }
        server.listings += auction("lowest", Items.DRIED_KELP_BLOCK, 64, 3600.0, "RivalThree")
        server.runFor(smp, 60)
        return Profit(server, smp)
    }

    private fun auctioneer(server: MockSmpServer, canReprice: Boolean): Smp {
        val all = server.senses.commands
        val listOnly = all.copy(market = all.market.copy(auction = null, auctionManage = null, postOrder = null))
        val senses = object : Senses by server.senses {
            override val commands = if (canReprice) all else listOnly
        }
        val options = Options(
            economy = quickEconomy().copy(
                auctionSlots = 1,
                auctionCooldownTicks = 6,
                listingTtlTicks = 800L,
                maxPostedOrders = 1,
            ),
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        )
        return smpOf(senses, options)
    }

    @Test
    fun `buys what is priced too low and never the bait`() {
        val patient = tradeAmongBaits(minSamples = 999)
        val trading = tradeAmongBaits(minSamples = 3)

        assertEquals(0, patient.smp.done("SnipingAuction"))
        assertEquals(0.0, patient.server.balance - 8_000.0, 1e-6)
        assertEquals(BAITS, trading.server.listings.map { it.id }.filter { it in BAITS }.toSet(), "bought bait")
        assertEquals(2, trading.smp.done("SnipingAuction"))
        val rejected = assertNotNull(trading.smp.session).trader.fairValue.rejectedBaits
        assertTrue(rejected >= 3, "saw $rejected baits")
        val profit = trading.server.balance - 8_000.0
        assertTrue(profit >= 2_000.0, "profit of $profit")
        assertEquals(0, trading.server.combatTagViolations)
    }

    private fun tradeAmongBaits(minSamples: Int): Profit {
        val server = MockSmpServer(startingBalance = 8_000.0).livingAt(HOME)
        server.menus.listingsPerPage = 12
        server.sellQuotes += listOf(
            SellQuote(Items.DIAMOND, 100.0, "default"),
            SellQuote(Items.ENDER_CHEST, 120.0, "default"),
            SellQuote(Items.EMERALD, 50.0, "default"),
        )
        server.listings += listOf(
            auction("diamond-spoof-1", Items.DIAMOND, 1, 4_000.0, "Scammer"),
            auction("diamond-spoof-2", Items.DIAMOND, 1, 4_200.0, "Scammer"),
            auction("diamond-bait", Items.DIAMOND, 4, 3_400.0, "Scammer"),
            auction("emerald-spoof-1", Items.EMERALD, 1, 5_000.0, "Cheater"),
            auction("emerald-spoof-2", Items.EMERALD, 1, 4_900.0, "Cheater"),
            auction("emerald-spoof-3", Items.EMERALD, 1, 5_100.0, "Cheater"),
            auction("emerald-bait", Items.EMERALD, 1, 1_400.0, "Cheater"),
            auction("diamond-1", Items.DIAMOND, 4, 1_600.0, "Honest1"),
            auction("diamond-2", Items.DIAMOND, 4, 1_640.0, "Honest2"),
            auction("diamond-3", Items.DIAMOND, 4, 1_560.0, "Honest3"),
            auction("diamond-cheap", Items.DIAMOND, 8, 1_200.0, "Hasty1"),
            auction("chest-1", Items.ENDER_CHEST, 1, 800.0, "Vault1"),
            auction("chest-2", Items.ENDER_CHEST, 1, 820.0, "Vault2"),
            auction("chest-3", Items.ENDER_CHEST, 1, 790.0, "Vault3"),
            auction("chest-cheap", Items.ENDER_CHEST, 2, 600.0, "Hasty2"),
        )
        val smp = trader(server, FairValueOptions(minSamples = minSamples, minDistinctSellers = minSamples), 100.0)
        server.runFor(smp, 160)
        return Profit(server, smp)
    }

    @Test
    fun `forgets old prices after a crash`() {
        val stubborn = tradeThroughCrash(halfLifeTicks = 0L)
        val adapting = tradeThroughCrash(halfLifeTicks = 40L)

        assertFalse(stubborn.has("overpriced"), "without forgetting it has to fall for the old price")
        assertTrue(adapting.has("overpriced"), "paid a price from before the crash")
        assertFalse(adapting.has("deal"), "missed a deal after the crash")
        assertTrue(adapting.has("spoof"), "bought from a seller who faked the price")
        assertTrue(adapting.balance > stubborn.balance, "${adapting.balance} against ${stubborn.balance}")
        assertTrue(adapting.balance >= 5_250.0, "ended with ${adapting.balance}")
        assertEquals(0, adapting.combatTagViolations)
    }

    private fun MockSmpServer.has(listing: String) = listings.any { it.id == listing }

    private fun tradeThroughCrash(halfLifeTicks: Long): MockSmpServer {
        val server = MockSmpServer(startingBalance = 5_000.0).livingAt(HOME)
        server.menus.listingsPerPage = 16
        server.sellQuotes += SellQuote(Items.DIAMOND, 50.0, "default")
        server.listings += (1..10).map { auction("before-$it", Items.DIAMOND, 1, 395.0 + it % 3 * 5.0, "Seller$it") }
        val smp = trader(server, FairValueOptions(halfLifeTicks = halfLifeTicks), 50.0)
        server.runFor(smp, 16)
        server.listings.clear()
        server.runFor(smp, 140)
        server.listings += listOf(
            auction("after-1", Items.DIAMOND, 1, 195.0, "CrashSeller1"),
            auction("after-2", Items.DIAMOND, 1, 200.0, "CrashSeller2"),
            auction("after-3", Items.DIAMOND, 1, 205.0, "CrashSeller3"),
            auction("overpriced", Items.DIAMOND, 4, 920.0, "StaleHolder"),
            auction("spoof", Items.DIAMOND, 1, 1_800.0, "SpoofBot"),
        )
        server.runFor(smp, 24)
        server.listings += auction("deal", Items.DIAMOND, 4, 400.0, "Hasty")
        server.runFor(smp, 80)
        return server
    }

    private fun trader(server: MockSmpServer, fairValue: FairValueOptions, minProfit: Double): Smp {
        val economy = quickEconomy().copy(minProfit = minProfit, auctionCooldownTicks = 4, fairValue = fairValue)
        val options = Options(
            economy = economy,
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        )
        return smpOf(server.senses, options, StashState(home = HOME))
    }

    @Test
    fun `learns a higher price from several sellers but not from one`() {
        val tracker = FairValueTracker(FairValueOptions(halfLifeTicks = 100L))
        tracker.observe((1..6).map { auction("old-$it", Items.DIAMOND, 1, 400.0, "Seller$it") }, nowTicks = 10L)
        assertEquals(400.0, assertNotNull(tracker.estimate(Items.DIAMOND, 10L)).fairValue, 1.0)

        val higher = listOf(
            auction("new-1", Items.DIAMOND, 1, 700.0, "First"),
            auction("new-2", Items.DIAMOND, 1, 710.0, "Second"),
            auction("new-3", Items.DIAMOND, 1, 690.0, "Third"),
        )
        tracker.observe(higher, nowTicks = 450L)
        val learned = assertNotNull(tracker.estimate(Items.DIAMOND, 450L))
        assertTrue(learned.isConfident && learned.fairValue >= 600.0, "learned $learned")
        assertTrue(tracker.isOverpriced(auction("fake", Items.DIAMOND, 1, 3_000.0, "Scammer")))
    }

    @Test
    fun `tracks an auction from the main inventory only when the server took it`() {
        val rejected = MockSmpServer(startingBalance = 1_000.0).livingAt(HOME)
        rejected.market.instantAuctionSell = false
        rejected.listings += auction("rival", Items.DRIED_KELP_BLOCK, 16, 4_000.0, "Rival")
        rejected.mcPlayer.inventory.setItem(10, mcStack(Items.DRIED_KELP_BLOCK, 16))
        val refusingSenses = object : Senses by rejected.senses {
            override fun sendCommand(command: String) {
                if (!command.startsWith("/ah sell")) rejected.senses.sendCommand(command)
            }
        }
        val refusingSmp = auctioneer(rejected, canReprice = false).let {
            smpOf(refusingSenses, it.config.options)
        }
        rejected.runFor(refusingSmp, 16)
        assertEquals(0, refusingSmp.auctions.auctions.size, "refused listing must not be tracked")
        assertEquals(0, refusingSmp.count(Stat.AUCTIONS_LISTED), "refused listing must not count as listed")
        assertEquals(16, rejected.carried(Items.DRIED_KELP_BLOCK))

        val accepted = MockSmpServer(startingBalance = 1_000.0).livingAt(HOME)
        accepted.market.instantAuctionSell = false
        accepted.market.ownAuctionBuyDelayTicks = 200
        accepted.listings += auction("rival", Items.DRIED_KELP_BLOCK, 16, 4_000.0, "Rival")
        accepted.mcPlayer.inventory.setItem(8, mcStack(Items.COBBLESTONE, 64))
        accepted.mcPlayer.inventory.setItem(10, mcStack(Items.DRIED_KELP_BLOCK, 16))
        val acceptingSmp = auctioneer(accepted, canReprice = false)
        accepted.runFor(acceptingSmp, 16)
        assertEquals(1, accepted.market.ownAuctions.size, "server took the stack")
        assertEquals(1, acceptingSmp.auctions.auctions.size, "accepted listing must be tracked")
        assertEquals(16, acceptingSmp.count(Stat.ITEMS_SOLD), "accepted listing must record its count")
    }

    private companion object {
        const val SERVER_PRICE = 3840.0
        val BAITS = setOf(
            "diamond-spoof-1", "diamond-spoof-2", "diamond-bait",
            "emerald-spoof-1", "emerald-spoof-2", "emerald-spoof-3", "emerald-bait",
        )
    }
}
