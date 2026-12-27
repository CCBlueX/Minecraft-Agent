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

import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Conversion
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.market.scanBuyOrders
import net.ccbluex.agent.skills.market.scanListings
import net.ccbluex.agent.skills.market.scanShopQuotes

/**
 * Stale-aware live market cache for [Session]: merges tooltip-scanned auction listings, buy orders and shop sell
 * quotes with the host's [Economy], updating local depth immediately after purchases or order deliveries.
 *
 * @agent gemini-4-neon
 */
internal class MarketCache {

    private var scannedListings: MutableList<Listing> = ArrayList()
    private var scannedOrders: MutableList<BuyOrder> = ArrayList()
    private var scannedQuotes: MutableList<SellQuote> = ArrayList()
    var lastScanTick: Long = -1L
        private set

    fun needsScan(nowTicks: Long, base: Economy, commands: MarketCommands, intervalTicks: Int): Boolean {
        if (intervalTicks <= 0) return false
        val hasScannableMenu = commands.auction != null || commands.orders != null || commands.shop != null
        if (!hasScannableMenu) return false
        val baseHasNoMarket = base.listings.isEmpty() && base.buyOrders.isEmpty() && base.sellQuotes.isEmpty()
        if (lastScanTick < 0L) return baseHasNoMarket
        return nowTicks - lastScanTick >= intervalTicks
    }

    fun update(
        nowTicks: Long,
        listings: List<Listing>,
        orders: List<BuyOrder>,
        quotes: List<SellQuote>,
    ) {
        lastScanTick = nowTicks
        if (listings.isNotEmpty()) scannedListings = listings.toMutableList()
        if (orders.isNotEmpty()) scannedOrders = orders.toMutableList()
        if (quotes.isNotEmpty()) scannedQuotes = quotes.toMutableList()
    }

    fun markScannedEmpty(nowTicks: Long) {
        lastScanTick = nowTicks
    }

    fun markListingBought(listing: Listing) {
        if (listing.source != ListingSource.AUCTION) return
        scannedListings.removeAll { it.id == listing.id }
    }

    fun markOrderDelivered(order: BuyOrder, delivered: Int) {
        if (delivered <= 0) return
        val index = scannedOrders.indexOfFirst { it.id == order.id }
        if (index < 0) return
        val left = (scannedOrders[index].remaining - delivered).coerceAtLeast(0)
        if (left == 0) {
            scannedOrders.removeAt(index)
        } else {
            scannedOrders[index] = scannedOrders[index].copy(remaining = left)
        }
    }

    fun view(base: Economy): Economy {
        if (scannedListings.isEmpty() && scannedOrders.isEmpty() && scannedQuotes.isEmpty()) return base
        return object : Economy {
            override val balance: Double get() = base.balance
            override val secondaryBalance: Double get() = base.secondaryBalance
            override fun sellMultiplier(category: String): Double = base.sellMultiplier(category)
            override val conversions: List<Conversion> get() = base.conversions
            override val listings: List<Listing>
                get() = if (base.listings.isNotEmpty()) base.listings else scannedListings.toList()
            override val buyOrders: List<BuyOrder>
                get() = if (base.buyOrders.isNotEmpty()) base.buyOrders else scannedOrders.toList()
            override val sellQuotes: List<SellQuote>
                get() = if (base.sellQuotes.isNotEmpty()) base.sellQuotes else scannedQuotes.toList()
        }
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.needsMarketScan(): Boolean {
    if (ticks < tradeRetryAt) return false
    val base = senses.economy ?: return false
    return marketCache.needsScan(ticks, base, senses.commands.market, options.economy.live.scanIntervalTicks)
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.scanLiveMarket() {
    if (senses.isCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    val market = senses.commands.market
    var pages = 0
    val listings = ArrayList<Listing>()
    val orders = ArrayList<BuyOrder>()
    val quotes = ArrayList<SellQuote>()
    if (market.auction != null) {
        val result = agent.scanListings(
            openCommand = { senses.sendCommand(market.auction) },
            source = ListingSource.AUCTION,
            spec = options.economy.shopMenu,
            abort = abortCheck(),
        )
        pages += result.pagesScanned
        listings += result.entries
    }
    if (market.orders != null && !abortCheck().asBoolean) {
        val result = agent.scanBuyOrders(
            openCommand = { senses.sendCommand(market.orders) },
            spec = options.economy.orderMenu,
            abort = abortCheck(),
        )
        pages += result.pagesScanned
        orders += result.entries
    }
    if (market.shop != null && !abortCheck().asBoolean) {
        val result = agent.scanShopQuotes(
            openCommand = { senses.sendCommand(market.shop) },
            spec = options.economy.shopMenu,
            abort = abortCheck(),
        )
        pages += result.pagesScanned
        quotes += result.entries
    }
    if (listings.isNotEmpty() || orders.isNotEmpty() || quotes.isNotEmpty()) {
        marketCache.update(ticks, listings, orders, quotes)
    } else {
        marketCache.markScannedEmpty(ticks)
    }
    menuScansCompleted++
    menuPagesScanned += pages
}
