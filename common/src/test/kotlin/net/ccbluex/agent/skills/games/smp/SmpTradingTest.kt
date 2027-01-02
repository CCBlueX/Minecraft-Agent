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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.market.Arbitrage
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.SaleChannel
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpTradingTest {

    @Test
    fun `reads the market in its menus and resells what it finds`() {
        val (server, smp) = menuOnlyMarket()
        val known = assertNotNull(server.senses.economy)
        assertTrue(known.listings.isEmpty() && known.buyOrders.isEmpty() && known.sellQuotes.isEmpty())

        server.runFor(smp, 320)

        assertTrue(smp.done("ScanningMarket") >= 1)
        for (command in listOf("/ah", "/orders", "/shop")) {
            assertTrue(command in server.commandLog, "never looked at $command: ${server.commandLog}")
        }
        assertTrue(smp.done("Arbitrage") >= 2, "resold ${smp.done("Arbitrage")} of 2 listings")
        assertTrue(server.orderRevenue >= 6700.0, "earned ${server.orderRevenue}")
        assertTrue(server.balance - 2000.0 >= 4600.0, "profit of ${server.balance - 2000.0}")
        assertEquals(0, server.combatTagViolations)
    }

    private fun menuOnlyMarket(): Pair<MockSmpServer, Smp> {
        val server = MockSmpServer(startingBalance = 2000.0, exposeRawEconomy = false).livingAt(HOME)
        server.listings += listOf(
            auction("kelp", Items.DRIED_KELP_BLOCK, 16, 1200.0, "BulkSeller"),
            auction("bamboo", Items.BAMBOO_BLOCK, 16, 900.0, "BambooKing"),
        )
        server.buyOrders += listOf(
            BuyOrder("order-kelp", Items.DRIED_KELP_BLOCK, 260.0, remaining = 32, buyer = "MegaBuyer"),
            BuyOrder("order-bamboo", Items.BAMBOO_BLOCK, 160.0, remaining = 32, buyer = "CraftBuyer"),
        )
        server.sellQuotes += SellQuote(Items.BAMBOO, 12.0, "crops")
        val economy = quickEconomy(pageDelayTicks = 2, scanIntervalTicks = 600)
        val options = Options(economy = economy.copy(reserveBalance = 300.0, minMargin = 0.25, minProfit = 200.0))
        return server to smpOf(server.senses, options)
    }

    @Test
    fun `leaves an auction somebody else won and processes kelp once blocks sell for more`() {
        val (server, smp) = racedMarket()

        server.runFor(smp, 120)
        val market = assertNotNull(smp.session).trader.market
        assertTrue(market.invalidated >= 1, "still trusts the sold listing")
        assertTrue(smp.done("Arbitrage") >= 1, "never took the other deal")
        assertTrue(server.orderRevenue >= 2880.0, "earned ${server.orderRevenue}")
        val visits = server.commandLog.count { it == "/ah" }
        assertTrue(visits <= 2, "opened /ah $visits times")

        server.sellRevenue = 0.0
        server.giveItem(Items.KELP, 18)
        server.giveItem(Items.COAL, 4)
        server.multipliers["blocks"] = 2.8
        server.chat.scoreboardLines += "§bSell Multiplier (blocks): §a2.8x"
        server.runFor(smp, 260)

        assertTrue(market.multiplierShifts >= 1, "missed the multiplier on the scoreboard")
        assertTrue(smp.done("Trading") >= 1)
        assertTrue(server.sellRevenue >= 780.0, "two blocks at 2.8 times 140 brought ${server.sellRevenue}")
        assertEquals(0, server.carried(Items.KELP))
    }

    private fun racedMarket(): Pair<MockSmpServer, Smp> {
        val server = MockSmpServer(startingBalance = 2000.0).livingAt(HOME)
        server.multipliers["blocks"] = 1.0
        server.listings += listOf(
            auction("raced", Items.DRIED_KELP_BLOCK, 16, 900.0),
            auction("backup", Items.BAMBOO_BLOCK, 16, 800.0),
        )
        server.market.racedListingIds += "raced"
        server.buyOrders += listOf(
            BuyOrder("order-kelp", Items.DRIED_KELP_BLOCK, 260.0, remaining = 32),
            BuyOrder("order-bamboo", Items.BAMBOO_BLOCK, 180.0, remaining = 32),
        )
        server.sellQuotes += listOf(
            SellQuote(Items.KELP, 10.0, "crops"),
            SellQuote(Items.DRIED_KELP, 12.0, "crops"),
            SellQuote(Items.DRIED_KELP_BLOCK, 140.0, "blocks"),
        )
        server.place(McBlocks.SMOKER, BlockPos(302, 10, 300))
        server.place(McBlocks.CRAFTING_TABLE, BlockPos(300, 10, 302))
        val economy = quickEconomy(pageDelayTicks = 2, scanIntervalTicks = 600)
        val options = Options(
            economy = economy.copy(reserveBalance = 300.0, minMargin = 0.2, minProfit = 100.0),
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        )
        return server to smpOf(server.senses, options)
    }

    @Test
    fun `fills a large order from its chest in several trips`() {
        val (server, smp, chest) = largeOrderScene()
        server.runFor(smp, 240)

        assertEquals(0, server.buyOrders.single().remaining, "items still ordered")
        assertEquals(0, server.storedIn(chest), "items left in the chest")
        assertEquals(0, server.carried(Items.DRIED_KELP_BLOCK), "items left in the inventory")
        assertEquals(192 * 240.0, server.orderRevenue, 1e-6)
        assertEquals(0, smp.auctions.remaining(server.buyOrders.single()))
        val trips = server.commandLog.count { it == "/orders" }
        assertTrue(trips >= 3, "needed $trips trips")
    }

    @Test
    fun `processes a cheap listing when that earns more than reselling another`() {
        val server = MockSmpServer(startingBalance = 2_000.0).livingAt(HOME)
        server.menus.listingsPerPage = 12
        server.place(McBlocks.CRAFTING_TABLE, BlockPos(300, 10, 301))
        server.place(McBlocks.SMOKER, BlockPos(301, 10, 300))
        server.giveItem(Items.COAL, 8)
        server.listings += listOf(
            auction("cane", Items.SUGAR_CANE, 16, 160.0, "CaneSeller"),
            auction("raw-kelp", Items.KELP, 18, 90.0, "KelpSeller"),
            shopOffer("coal", Items.COAL, 8, 320.0),
        )
        server.buyOrders += listOf(
            BuyOrder("order-cane", Items.SUGAR_CANE, unitPrice = 15.0, remaining = 16, buyer = "SmallBuyer"),
            BuyOrder("order-kelp", Items.DRIED_KELP_BLOCK, unitPrice = 2_000.0, remaining = 8, buyer = "BulkBuyer"),
        )
        val deals = Arbitrage.find(server.economy, DEALS)
        val resale = deals.first { it.plan.steps.isEmpty() }
        val best = deals.first()
        assertTrue(best.profitPerMinute > resale.profitPerMinute)
        assertEquals(SaleChannel.BUY_ORDER, best.plan.sale.channel)
        assertEquals(Items.DRIED_KELP_BLOCK, best.plan.output)
        assertEquals(2, best.plan.produced)

        val options = Options(
            economy = DEALS.copy(auctionCooldownTicks = 6),
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        )
        val smp = smpOf(server.senses, options, StashState(home = HOME))
        server.runFor(smp, 240)

        assertTrue(smp.done("Arbitrage") >= 1)
        assertTrue(server.orderRevenue >= 4_000.0, "earned ${server.orderRevenue}")
        assertEquals(0, server.combatTagViolations)
    }

    @Test
    fun `sells what it processed to the server or at auction when nobody orders it`() {
        val serverBuys = object : Economy {
            override val balance = 2_000.0
            override fun sellMultiplier(category: String) = if (category == "blocks") 3.0 else 1.0
            override val listings = listOf(auction("bamboo", Items.BAMBOO, 27, 90.0, "BambooSeller"))
            override val sellQuotes = listOf(SellQuote(Items.BAMBOO_BLOCK, 100.0, "blocks"))
        }
        val direct = Arbitrage.find(serverBuys, DEALS).first().plan.sale
        assertEquals(SaleChannel.DIRECT_SELL, direct.channel)
        assertEquals(900.0, direct.revenue, 1e-6)

        val playersBuy = object : Economy {
            override val balance = 2_000.0
            override fun sellMultiplier(category: String) = 1.0
            override val listings = listOf(
                auction("cane", Items.SUGAR_CANE, 9, 45.0, "CaneFarmer"),
                auction("paper", Items.PAPER, 9, 900.0, "PaperRival"),
            )
        }
        val auctioned = Arbitrage.find(playersBuy, DEALS).first()
        assertEquals(SaleChannel.AUCTION_HOUSE, auctioned.plan.sale.channel)
        assertTrue(auctioned.plan.sale.fee > 0.0)
        assertTrue(auctioned.netProfit > 600.0, "profit of ${auctioned.netProfit}")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `clears cached listings after an empty market scan`() {
        val server = MockSmpServer(startingBalance = 2000.0, exposeRawEconomy = false).livingAt(HOME)
        server.listings += auction("kelp", Items.DRIED_KELP_BLOCK, 16, 1200.0, "BulkSeller")
        val economy = quickEconomy(pageDelayTicks = 2, scanIntervalTicks = 20).copy(reserveBalance = 2000.0)
        val smp = smpOf(server.senses, Options(economy = economy, restock = RestockOptions.NONE))

        server.runFor(smp, 80)
        assertEquals(1, smp.running.economy?.listings?.size, "initial scan should cache the listing")

        val scansBefore = smp.done("ScanningMarket")
        server.listings.clear()
        server.runFor(smp, 80)
        assertTrue(smp.done("ScanningMarket") > scansBefore, "never ran a second market scan")
        assertTrue(smp.running.economy?.listings.orEmpty().isEmpty(), "kept stale listings after an empty scan")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `does not open the shop for an auction listing without an auction house`() {
        val server = MockSmpServer(startingBalance = 2_000.0).livingAt(HOME)
        val listing = auction("ah-only", Items.DIAMOND, 1, 100.0, "Seller")
        val noAuction = object : Senses by server.senses {
            override val commands: Commands = Commands(market = MarketCommands(shop = "/shop", auction = null))
        }
        val session = Session(server.agent, noAuction, SmpConfig(options = quickOptions()))
        val scope = TickScope()
        var bought = true
        val job = scope.launch { bought = session.buy(listing) }
        repeat(20) {
            if (job.isCompleted) return@repeat
            server.tick()
            scope.tick()
        }
        assertFalse(bought)
        assertTrue("/shop" !in server.commandLog, "opened /shop for an auction listing: ${server.commandLog}")
        assertEquals(1, session.trader.market.invalidated, "would pick the same listing again")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `orders raw iron only where it can smelt it`() {
        val server = MockSmpServer(startingBalance = 5_000.0).livingAt(HOME)
        server.sellQuotes += SellQuote(Items.IRON_INGOT, 100.0, "ores")
        val smp = smpOf(server.senses, Options(economy = quickEconomy(), restock = RestockOptions.NONE))
        server.runFor(smp, 1)
        assertNull(smp.running.trader.orderToPost(), "ordered what it cannot process")

        server.giveItem(Items.FURNACE, 1)
        server.giveItem(Items.COAL, 8)
        assertEquals(Items.RAW_IRON, smp.running.trader.orderToPost()?.input)
    }

    private companion object {
        val DEALS = quickEconomy().copy(reserveBalance = 200.0, minMargin = 0.15, minProfit = 25.0)
    }
}
