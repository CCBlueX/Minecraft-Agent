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

import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.market.FairValueTracker.History
import net.ccbluex.agent.skills.market.FairValueTracker.Sample
import java.util.Locale
import kotlin.math.pow

/**
 * The prices of one item. Every seller counts as one quote and none of them as more than the others together.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class FairValueBook(private val options: FairValueOptions, history: History = History()) {
    var history = history
        private set
    private val saleTicks = ArrayDeque<Long>()

    private class Quote(val price: Double, val weight: Double)

    private class Quotes(val sorted: List<Quote>, val sellers: Int, val freshSellers: Int)

    fun recordSale(tick: Long) {
        saleTicks.addLast(tick)
        if (saleTicks.size > options.windowSize) saleTicks.removeFirst()
    }

    fun velocity(now: Long): Double {
        val seen = history.samples.sumOf { decay(now - it.tick) }
        val sold = saleTicks.sumOf { decay(now - it) }
        val sellers = (quotes(now).freshSellers.toDouble() / options.minDistinctSellers).coerceIn(0.25, 1.25)
        if (saleTicks.isEmpty()) return (seen * 0.12 * sellers).coerceIn(0.05, 1.25)
        return ((seen / 6.0).coerceAtMost(0.9) * sellers + (sold * 0.45).coerceAtMost(1.1)).coerceIn(0.05, 2.0)
    }

    fun add(sample: Sample): Boolean {
        val samples = history.samples
        if (sample.listingId.isNotEmpty() && samples.any { it.listingId == sample.listingId }) return false
        val before = estimate(sample.tick)
        val old = history
        history = old.copy(samples = (samples + sample).takeLast(options.windowSize))

        val quotes = quotes(sample.tick)
        val median = percentile(quotes.sorted, 0.5)
        if (before == null || !before.isConfident) {
            history = history.copy(ewma = median, ewmaTick = sample.tick)
            return true
        }
        if (sample.unitPrice > maxOf(before.fairValue, median) * options.maxSpikeRatio) return true
        val fenced = sample.unitPrice.coerceIn(
            minOf(before.lower, median * (1.0 - MIN_SPREAD)),
            maxOf(before.upper, median * (1.0 + MIN_SPREAD)),
        )
        val ewma = options.ewmaAlpha * fenced + (1.0 - options.ewmaAlpha) * ewmaAt(sample.tick, median)
        val isThin = quotes.sellers < options.minDistinctSellers
        history = history.copy(ewma = if (isThin) minOf(ewma, median) else ewma, ewmaTick = sample.tick)
        return true
    }

    fun estimate(now: Long): FairValueEstimate? {
        if (history.samples.isEmpty()) return null
        val quotes = quotes(now)
        val median = percentile(quotes.sorted, 0.5)
        val isWide = quotes.sorted.size >= 4
        val low = if (isWide) percentile(quotes.sorted, 0.25) else median
        val high = if (isWide) percentile(quotes.sorted, 0.75) else median
        val margin = maxOf((high - low) * options.iqrMultiplier, median * MIN_SPREAD)
        return FairValueEstimate(
            median = median,
            ewma = ewmaAt(now, median),
            lower = (low - margin).coerceAtLeast(0.0),
            upper = high + margin,
            sampleCount = quotes.sorted.size,
            distinctSellers = quotes.sellers,
            isConfident = quotes.sorted.size >= options.minSamples &&
                minOf(quotes.sellers, quotes.freshSellers) >= options.minDistinctSellers,
        )
    }

    /**
     * Whether a listing comes from a seller who sets the price alone, or is the high end of a wide spread.
     */
    fun isSuspicious(listing: Listing): Boolean {
        val prices = history.samples.map { it.unitPrice }
        val low = prices.minOrNull() ?: return false
        val bySeller = history.samples.count { listing.isBy(it.seller) }
        return bySeller >= 2 || prices.max() >= low * 2.0 && listing.unitPrice >= low
    }

    private fun ewmaAt(now: Long, median: Double): Double {
        val kept = decay(now - history.ewmaTick)
        return history.ewma * kept + median * (1.0 - kept)
    }

    private fun quotes(now: Long): Quotes {
        val isNamed = history.samples.any { it.seller.isNotEmpty() }
        val quotes = history.samples
            .groupBy { if (isNamed) it.seller.lowercase(Locale.ROOT) else it }
            .values.map { samples ->
                val own = samples.map { Quote(it.unitPrice, decay(now - it.tick)) }
                Quote(percentile(own.sortedBy { it.price }, 0.5), own.maxOf { it.weight })
            }
        val total = quotes.sumOf { it.weight }
        val capped = if (quotes.size < 2) {
            quotes
        } else {
            quotes.map { Quote(it.price, minOf(it.weight, (total - it.weight) * MAX_SHARE)) }
        }
        return Quotes(capped.sortedBy { it.price }, quotes.size, quotes.count { it.weight >= FRESH_WEIGHT })
    }

    private fun percentile(sorted: List<Quote>, share: Double): Double {
        val total = sorted.sumOf { it.weight }
        if (total <= 0.0) return sorted.getOrNull(sorted.size / 2)?.price ?: 0.0
        var below = 0.0
        var previous: Pair<Double, Double>? = null
        for (quote in sorted) {
            val center = (below + quote.weight / 2.0) / total
            if (share <= center) {
                val (lowCenter, lowPrice) = previous ?: return quote.price
                val fraction = (share - lowCenter) / (center - lowCenter).coerceAtLeast(1.0E-12)
                return lowPrice + (quote.price - lowPrice) * fraction
            }
            below += quote.weight
            previous = center to quote.price
        }
        return sorted.last().price
    }

    private fun decay(age: Long): Double =
        if (age <= 0L || options.halfLifeTicks <= 0L) 1.0 else 0.5.pow(age.toDouble() / options.halfLifeTicks)

    private companion object {
        const val MIN_SPREAD = 0.25
        const val MAX_SHARE = 0.45
        const val FRESH_WEIGHT = 0.05
    }
}
