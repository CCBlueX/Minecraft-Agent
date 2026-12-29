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
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.market.scanBuyOrders
import net.ccbluex.agent.skills.market.scanListings
import net.ccbluex.agent.skills.market.scanShopQuotes
import java.util.Locale

/**
 * Stale-aware live market cache for [Session]: merges tooltip-scanned auction listings, buy orders and shop sell
 * quotes with the host's [Economy], applies real-time [ServerEvent] balance/multiplier updates, tracks rolling
 * median + EWMA fair-value baselines via [FairValueTracker], and immediately blacklists raced or sold-out listings
 * and filled orders so the bot never loops on stale entries.
 *
 * @agent gemini-4-neon
 */
internal class MarketCache(
    fairValueOptions: FairValueOptions = FairValueOptions(),
    private val ledger: PartyMarketLedger? = null,
    private val memberName: String = "",
) {

    internal val fairValue: FairValueTracker = ledger?.fairValue ?: FairValueTracker(fairValueOptions)
    private var scannedListings: MutableList<Listing> = ArrayList()
    private var scannedOrders: MutableList<BuyOrder> = ArrayList()
    private var scannedQuotes: MutableList<SellQuote> = ArrayList()
    private val blacklistedListings = LinkedHashMap<String, Long>()
    private val blacklistedOrders = LinkedHashMap<String, Long>()
    private val liveMultipliers = LinkedHashMap<String, Double>()
    private val stackedMultipliers = LinkedHashMap<String, Double>()
    private var globalMultiplier: Double? = null
    private var liveBalance: Double? = null
    private var liveSecondaryBalance: Double? = null
    private var lastAttemptedListingId: String? = null
    private var lastAttemptedOrderId: String? = null

    var lastScanTick: Long = -1L
        private set
    var listingsInvalidated: Int = 0
        private set
    var multiplierShifts: Int = 0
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
        pruneBlacklists(nowTicks)
        if (listings.isNotEmpty()) {
            val active = listings.filter { it.id !in blacklistedListings }
            scannedListings = active.toMutableList()
            fairValue.observeAll(active, nowTicks)
        }
        if (orders.isNotEmpty()) {
            scannedOrders = orders.filter { it.id !in blacklistedOrders }.toMutableList()
        }
        if (quotes.isNotEmpty()) scannedQuotes = quotes.toMutableList()
    }

    fun observe(listings: Collection<Listing>, nowTicks: Long) {
        if (listings.isNotEmpty()) fairValue.observeAll(listings, nowTicks)
    }

    fun snapshot(): MarketSnapshot = MarketSnapshot(
        fairValues = fairValue.snapshot(),
        liveBalance = liveBalance,
        liveSecondaryBalance = liveSecondaryBalance,
        globalMultiplier = globalMultiplier,
        categoryMultipliers = liveMultipliers.toMap(),
        stackedMultipliers = stackedMultipliers.toMap(),
    )

    fun restore(snapshot: MarketSnapshot) {
        fairValue.restore(snapshot.fairValues)
        liveBalance = snapshot.liveBalance
        liveSecondaryBalance = snapshot.liveSecondaryBalance
        globalMultiplier = snapshot.globalMultiplier
        liveMultipliers.clear()
        liveMultipliers.putAll(snapshot.categoryMultipliers)
        stackedMultipliers.clear()
        stackedMultipliers.putAll(snapshot.stackedMultipliers)
    }

    fun markScannedEmpty(nowTicks: Long) {
        lastScanTick = nowTicks
    }

    fun recordAttemptedListing(listing: Listing) {
        lastAttemptedListingId = listing.id
    }

    fun recordAttemptedOrder(order: BuyOrder) {
        lastAttemptedOrderId = order.id
    }

    fun markListingBought(listing: Listing, nowTicks: Long = 0L) {
        if (lastAttemptedListingId == listing.id) lastAttemptedListingId = null
        if (listing.source != ListingSource.AUCTION) return
        scannedListings.removeAll { it.id == listing.id }
        ledger?.markListingBought(listing.id, nowTicks)
    }

    fun blacklistListing(id: String, nowTicks: Long) {
        if (blacklistedListings.put(id, nowTicks + BLACKLIST_TICKS) == null) listingsInvalidated++
        scannedListings.removeAll { it.id == id }
        if (lastAttemptedListingId == id) lastAttemptedListingId = null
        ledger?.blacklistListing(id, nowTicks)
    }

    fun blacklistOrder(id: String, nowTicks: Long) {
        if (blacklistedOrders.put(id, nowTicks + BLACKLIST_TICKS) == null) listingsInvalidated++
        scannedOrders.removeAll { it.id == id }
        if (lastAttemptedOrderId == id) lastAttemptedOrderId = null
        ledger?.blacklistOrder(id, nowTicks)
    }

    fun markOrderDelivered(order: BuyOrder, delivered: Int) {
        if (lastAttemptedOrderId == order.id) lastAttemptedOrderId = null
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

    fun applyEvent(event: ServerEvent, nowTicks: Long) {
        when (event) {
            is ServerEvent.BalanceUpdated -> liveBalance = event.balance
            is ServerEvent.SecondaryCurrencyUpdated -> liveSecondaryBalance = event.balance
            is ServerEvent.MultiplierUpdated -> {
                val key = event.category.lowercase(Locale.ROOT)
                when {
                    key == "all" -> globalMultiplier = event.multiplier
                    key in STACK_CATEGORIES -> stackedMultipliers[key] = event.multiplier
                    else -> liveMultipliers[key] = event.multiplier
                }
                multiplierShifts++
            }
            is ServerEvent.ListingUnavailable -> invalidateFromDetail(event.detail, nowTicks)
            is ServerEvent.CommandRejected -> invalidateFromDetail(event.reason, nowTicks)
            else -> Unit
        }
    }

    fun view(base: Economy, nowTicks: Long = 0L): Economy {
        pruneBlacklists(nowTicks)
        if (base.listings.isNotEmpty()) fairValue.observeAll(base.listings, nowTicks)
        val hasOverrides = ledger != null || scannedListings.isNotEmpty() || scannedOrders.isNotEmpty() ||
            scannedQuotes.isNotEmpty() || blacklistedListings.isNotEmpty() ||
            blacklistedOrders.isNotEmpty() || liveMultipliers.isNotEmpty() ||
            stackedMultipliers.isNotEmpty() || globalMultiplier != null ||
            liveBalance != null || liveSecondaryBalance != null
        if (!hasOverrides) return base
        return object : Economy {
            override val balance: Double get() = liveBalance ?: base.balance
            override val secondaryBalance: Double get() = liveSecondaryBalance ?: base.secondaryBalance
            override fun sellMultiplier(category: String): Double {
                val baseMult = liveMultipliers[category.lowercase(Locale.ROOT)]
                    ?: globalMultiplier
                    ?: base.sellMultiplier(category)
                val boost = stackedMultipliers.values.fold(1.0) { acc, value -> acc * value }
                return baseMult * boost
            }
            override val conversions: List<Conversion> get() = base.conversions
            override val listings: List<Listing>
                get() {
                    val source = if (base.listings.isNotEmpty()) base.listings else scannedListings
                    return source.filter {
                        it.id !in blacklistedListings &&
                            ledger?.isListingBlockedFor(memberName, it, nowTicks) != true
                    }
                }
            override val buyOrders: List<BuyOrder>
                get() {
                    val source = if (base.buyOrders.isNotEmpty()) base.buyOrders else scannedOrders
                    return source.filter {
                        it.id !in blacklistedOrders && ledger?.isOrderBlocked(it.id, nowTicks) != true
                    }
                }
            override val sellQuotes: List<SellQuote>
                get() = if (base.sellQuotes.isNotEmpty()) base.sellQuotes else scannedQuotes.toList()
        }
    }

    private fun invalidateFromDetail(detail: String, nowTicks: Long) {
        val lower = detail.lowercase(Locale.ROOT)
        val orderCue = "order" in lower
        val listingId = lastAttemptedListingId
        val orderId = lastAttemptedOrderId
        if (orderCue && orderId != null) {
            blacklistOrder(orderId, nowTicks)
        } else if (listingId != null) {
            blacklistListing(listingId, nowTicks)
        } else if (orderId != null) {
            blacklistOrder(orderId, nowTicks)
        }
    }

    private fun pruneBlacklists(nowTicks: Long) {
        if (nowTicks <= 0L) return
        blacklistedListings.entries.removeIf { it.value <= nowTicks }
        blacklistedOrders.entries.removeIf { it.value <= nowTicks }
    }

    private companion object {
        const val BLACKLIST_TICKS = 600L
        val STACK_CATEGORIES = setOf("booster", "event", "global_boost")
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
