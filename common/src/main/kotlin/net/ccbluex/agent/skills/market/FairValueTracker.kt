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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.world.item.Item

/**
 * When a price counts as known and how far a listing may be from it. Old prices weigh half after [halfLifeTicks].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class FairValueOptions @JvmOverloads constructor(
    public val windowSize: Int = 24,
    public val ewmaAlpha: Double = 0.25,
    public val minSamples: Int = 3,
    public val minDistinctSellers: Int = 3,
    public val minSnipeMargin: Double = 0.20,
    public val halfLifeTicks: Long = 6_000L,
    public val iqrMultiplier: Double = 1.5,
    public val maxSpikeRatio: Double = 2.5,
)

/**
 * What an item usually sells for; prices outside of [lower] to [upper] are outliers.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FairValueEstimate(
    public val median: Double,
    public val ewma: Double,
    public val lower: Double,
    public val upper: Double,
    public val sampleCount: Int,
    public val distinctSellers: Int,
    public val isConfident: Boolean,
) {
    public val fairValue: Double get() = minOf(median, ewma)
}

/**
 * A listing below its fair value, worth [expectedProfit] after the resale.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Snipe(
    public val listing: Listing,
    public val estimate: FairValueEstimate,
    public val expectedProfit: Double,
    public val velocity: Double,
)

/**
 * Learns the fair value of items from the auctions of many sellers, so that one seller cannot fake a price.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class FairValueTracker @JvmOverloads constructor(
    public val options: FairValueOptions = FairValueOptions(),
) {
    /**
     * One seen price of an item.
     */
    public data class Sample(
        public val listingId: String,
        public val unitPrice: Double,
        public val seller: String,
        public val tick: Long,
    )

    /**
     * All that is known of an item's price.
     */
    public data class History @JvmOverloads constructor(
        public val samples: List<Sample> = emptyList(),
        public val ewma: Double = 0.0,
        public val ewmaTick: Long = 0L,
    )

    private val books = LinkedHashMap<Item, FairValueBook>()
    private val baits = LinkedHashSet<String>()
    internal var now: Long = 0L
        private set

    public val trackedItems: Int get() = books.size

    /**
     * How many listings looked cheap and were a trap.
     */
    public var rejectedBaits: Int = 0
        private set

    /**
     * Learns from the auctions among [listings] and returns how many of them are new.
     */
    @JvmOverloads
    public fun observe(listings: Collection<Listing>, nowTicks: Long = now): Int {
        now = maxOf(now, nowTicks)
        return listings.filter { it.source == ListingSource.AUCTION && it.isBuyable }
            .sortedBy { it.unitPrice }
            .count { book(it.stack.item).add(Sample(it.id, it.unitPrice, it.seller.trim(), nowTicks)) }
    }

    @JvmOverloads
    public fun recordSale(item: Item, nowTicks: Long = now) {
        now = maxOf(now, nowTicks)
        book(item).recordSale(now)
    }

    /**
     * How fast auctions of an item sell, from 0 (never seen) to 2.
     */
    public fun velocity(item: Item): Double = books[item]?.velocity(now) ?: 0.0

    @JvmOverloads
    public fun estimate(item: Item, nowTicks: Long = now): FairValueEstimate? =
        books[item]?.estimate(maxOf(now, nowTicks))

    /**
     * Whether a listing costs more than [maxRatio] of what is known to be fair.
     */
    @JvmOverloads
    public fun isOverpriced(listing: Listing, maxRatio: Double = 1.25): Boolean {
        if (listing.source != ListingSource.AUCTION || !listing.isBuyable) return false
        val known = estimate(listing.stack.item)?.takeIf { it.isConfident } ?: return false
        return listing.unitPrice > minOf(known.upper, known.fairValue * minOf(maxRatio, options.maxSpikeRatio))
    }

    /**
     * The listings worth buying to sell them again, the best first.
     */
    @JvmOverloads
    public fun snipes(
        economy: Economy,
        options: EconomyOptions = EconomyOptions(),
        owner: String = "",
        committed: Map<Item, Double> = emptyMap(),
        nowTicks: Long = now,
    ): List<Snipe> {
        observe(economy.listings, nowTicks)
        return economy.listings
            .filter { it.source == ListingSource.AUCTION && it.isBuyable && !it.isBy(owner) }
            .filter {
                val item = it.stack.item
                it.price <= options.exposure.budgetFor(item, economy.balance, options.reserveBalance, committed)
            }
            .mapNotNull { snipe(it, economy, options) }
            .sortedWith(compareBy({ -it.expectedProfit * it.velocity }, { -it.expectedProfit }))
    }

    /** @agent gemini-4-neon */
    private fun snipe(listing: Listing, economy: Economy, options: EconomyOptions): Snipe? {
        val book = books[listing.stack.item] ?: return null
        val known = book.estimate(now) ?: return null
        val unit = listing.unitPrice
        val shop = economy.listings
            .filter { it.source == ListingSource.SHOP && it.isBuyable && it.stack.item == listing.stack.item }
            .minOfOrNull { it.unitPrice } ?: Double.MAX_VALUE
        val isBait = if (known.isConfident) {
            unit > minOf(known.upper, known.fairValue * BAIT_RATIO) || unit >= shop
        } else {
            book.isSuspicious(listing)
        }
        if (isBait && baits.add(listing.id)) {
            rejectedBaits++
            if (baits.size > 1_024) baits.removeFirst()
        }
        val velocity = book.velocity(now)
        if (isBait || !known.isConfident || velocity < options.exposure.minVelocity) return null
        val resale = minOf(known.fairValue, shop) * (1.0 - options.auctionUndercutRatio)
        val profit = resale * (1.0 - options.auctionTaxRate) - unit
        val total = profit * listing.stack.count
        if (total < options.minProfit || profit < unit * this.options.minSnipeMargin) return null
        return Snipe(listing, known, total, velocity)
    }

    /**
     * The history of every item, by its id.
     */
    public fun snapshot(): Map<String, History> = books.entries.associate { it.key.id to it.value.history }

    public fun restore(histories: Map<String, History>) {
        for ((id, history) in histories) {
            books[Item.of(id)] = FairValueBook(options, history)
            now = maxOf(now, history.ewmaTick, history.samples.maxOfOrNull { it.tick } ?: 0L)
        }
    }

    private fun book(item: Item) = books.getOrPut(item) { FairValueBook(options) }

    private companion object {
        const val BAIT_RATIO = 1.15
    }
}
