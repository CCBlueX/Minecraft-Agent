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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.SellQuote

/**
 * What the server said about money, and the fair values learned so far.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class MarketSnapshot @JvmOverloads constructor(
    public val fairValues: Map<String, FairValueTracker.History> = emptyMap(),
    public val balance: Double? = null,
    public val secondaryBalance: Double? = null,
    public val multipliers: Map<String, Double> = emptyMap(),
    public val boosts: Map<String, Double> = emptyMap(),
)

/**
 * The market as the host's economy, the scanned menus and the server's messages show it, without what others took.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MarketCache(private val session: Session) {
    private val ledger = session.config.ledger
    private val blockedUntil = HashMap<String, Long>()
    private var known = MarketSnapshot()
    private var listings: List<Listing> = emptyList()
    private var orders: List<BuyOrder> = emptyList()
    private var quotes: List<SellQuote> = emptyList()
    private var attempt: String? = null
    private var scannedAt = -1L
    private var observedAt = -1L
    val fairValue = ledger?.fairValue ?: FairValueTracker(session.options.economy.fairValue)

    /**
     * How often a sell multiplier changed.
     */
    var multiplierShifts = 0
        private set

    val invalidated: Int get() = blockedUntil.size

    fun needsScan(base: Economy): Boolean {
        val interval = session.options.economy.scanIntervalTicks
        val menus = session.senses.commands.market
        if (interval <= 0 || listOfNotNull(menus.auction, menus.orders, menus.shop).isEmpty()) return false
        if (scannedAt >= 0) return session.ticks - scannedAt >= interval
        return base.listings.isEmpty() && base.buyOrders.isEmpty() && base.sellQuotes.isEmpty()
    }

    /** @agent gemini-4-neon */
    fun scanned(listings: List<Listing>?, orders: List<BuyOrder>?, quotes: List<SellQuote>?) {
        scannedAt = session.ticks
        if (listings != null) {
            this.listings = listings
            fairValue.observe(listings, session.marketTicks)
        }
        if (orders != null) this.orders = orders
        if (quotes != null) this.quotes = quotes
    }

    /**
     * Remembers what the bot is buying or delivering, for when the server says it is gone.
     */
    fun attempt(id: String) {
        attempt = id
    }

    fun bought(listing: Listing) {
        attempt = null
        if (listing.source != ListingSource.AUCTION) return
        listings = listings.filter { it.id != listing.id }
        ledger?.block(listing.id, session.marketTicks)
    }

    fun delivered(order: BuyOrder, count: Int) {
        attempt = null
        orders = orders.map { if (it.id == order.id) it.copy(remaining = it.remaining - count) else it }
            .filter { it.remaining > 0 }
    }

    fun block(id: String) {
        attempt = null
        blockedUntil[id] = session.ticks + BLOCKED_TICKS
        ledger?.block(id, session.marketTicks)
    }

    fun onEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.BalanceUpdated -> known = known.copy(balance = event.balance)
            is ServerEvent.SecondaryCurrencyUpdated -> known = known.copy(secondaryBalance = event.balance)
            is ServerEvent.MultiplierUpdated -> {
                val change = event.category.lowercase() to event.multiplier
                known = if (event.isBoost) {
                    known.copy(boosts = known.boosts + change)
                } else {
                    known.copy(multipliers = known.multipliers + change)
                }
                multiplierShifts++
            }
            is ServerEvent.ListingUnavailable, is ServerEvent.CommandRejected -> attempt?.let(::block)
            else -> Unit
        }
    }

    fun view(base: Economy): Economy {
        if (observedAt != session.ticks) {
            observedAt = session.ticks
            fairValue.observe(base.listings, session.marketTicks)
        }
        return View(base)
    }

    fun snapshot(): MarketSnapshot = if (ledger == null) known.copy(fairValues = fairValue.snapshot()) else known

    fun restore(snapshot: MarketSnapshot) {
        known = snapshot.copy(fairValues = emptyMap())
        if (ledger == null) fairValue.restore(snapshot.fairValues)
    }

    private fun isBlocked(id: String): Boolean =
        (blockedUntil[id] ?: -1L) > session.ticks || ledger?.isBlocked(id, session.marketTicks) == true

    private inner class View(private val base: Economy) : Economy by base {
        override val balance: Double get() = known.balance ?: base.balance
        override val secondaryBalance: Double get() = known.secondaryBalance ?: base.secondaryBalance
        override val sellQuotes: List<SellQuote> get() = base.sellQuotes.ifEmpty { quotes }
        override val buyOrders: List<BuyOrder>
            get() = base.buyOrders.ifEmpty { orders }.filter { !isBlocked(it.id) }
        override val listings: List<Listing>
            get() = base.listings.ifEmpty { this@MarketCache.listings }.filter {
                !isBlocked(it.id) && ledger?.isBlocked(it, session.name, session.marketTicks) != true
            }

        /**
         * @agent gemini-4-neon
         * @agent claude-opus-5-6
         */
        override fun sellMultiplier(category: String): Double {
            val key = category.lowercase()
            val own = known.multipliers[key] ?: known.multipliers[ServerEvent.ALL_CATEGORIES]
            return known.boosts.filterKeys { it == key || it == ServerEvent.ALL_CATEGORIES }.values
                .fold(own ?: base.sellMultiplier(category), Double::times)
        }
    }

    private companion object {
        const val BLOCKED_TICKS = 600L
    }
}
