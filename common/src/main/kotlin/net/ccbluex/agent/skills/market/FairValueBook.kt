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

import net.ccbluex.agent.world.item.Item
import java.util.Locale

/**
 * Per-item time-weighted rolling quote book backing [FairValueTracker].
 *
 * @agent gemini-4-neon
 */
internal class FairValueBook(
    private val item: Item,
    private val options: FairValueOptions,
) {
    private val window = ArrayDeque<FairValueSample>()
    private val seenIds = HashSet<String>()
    private val fillTicks = ArrayDeque<Long>()
    private var ewma: Double = 0.0
    private var ewmaUpdatedTick: Long = 0L
    private var initialized = false
    var latestObservedTick: Long = 0L
        private set

    fun recordFill(nowTicks: Long) {
        val tick = maxOf(nowTicks, latestObservedTick)
        latestObservedTick = tick
        fillTicks.addLast(tick)
        val cap = options.windowSize.coerceAtLeast(4)
        while (fillTicks.size > cap) fillTicks.removeFirst()
    }

    fun liquidity(nowTicks: Long): LiquidityProfile {
        if (window.isEmpty() && fillTicks.isEmpty()) {
            return LiquidityProfile(item, 0.0, 0, 0, 0.0)
        }
        val now = maxOf(nowTicks, latestObservedTick)
        val reps = sellerRepresentatives(now)
        val hasTimestamps = now > 0L || window.any { it.observedAtTick > 0L } || fillTicks.any { it > 0L }
        if (!hasTimestamps) {
            return LiquidityProfile(item, 1.0, reps.distinctSellers, fillTicks.size, 1.0)
        }
        val halfLife = if (options.halfLifeTicks > 0L) options.halfLifeTicks else DEFAULT_VELOCITY_HALF_LIFE
        val obsWeight = window.sumOf { decayWeight(now - it.observedAtTick, halfLife) }
        val fillWeight = fillTicks.sumOf { decayWeight(now - it, halfLife) }
        val earliest = (window.map { it.observedAtTick } + fillTicks).minOrNull() ?: now
        val spanMinutes = maxOf(now - earliest, MIN_VELOCITY_SPAN_TICKS) / TICKS_PER_MINUTE
        val obsPerMin = obsWeight / spanMinutes
        val minSellers = options.minDistinctSellers.coerceAtLeast(1)
        val sellerFactor = (reps.freshSellers.toDouble() / minSellers).coerceIn(0.25, 1.25)
        val velocity = if (fillTicks.isNotEmpty()) {
            val cadence = (obsWeight / 6.0).coerceIn(0.0, 0.9) * sellerFactor
            val fillBoost = (fillWeight * 0.45).coerceAtMost(1.1)
            (cadence + fillBoost).coerceIn(MIN_VELOCITY_SCORE, MAX_VELOCITY_SCORE)
        } else {
            (obsWeight * 0.12 * sellerFactor).coerceIn(MIN_VELOCITY_SCORE, 1.25)
        }
        return LiquidityProfile(item, obsPerMin, reps.distinctSellers, fillTicks.size, velocity)
    }

    fun add(sample: FairValueSample): Boolean {
        if (sample.listingId.isNotEmpty() && !seenIds.add(sample.listingId)) return false
        val now = maxOf(sample.observedAtTick, latestObservedTick)
        val prior = if (initialized) computeEstimate(now) else null
        window.addLast(sample)
        latestObservedTick = now
        val cap = options.windowSize.coerceAtLeast(4)
        while (window.size > cap) {
            val dropped = window.removeFirst()
            if (dropped.listingId.isNotEmpty() && window.none { it.listingId == dropped.listingId }) {
                seenIds.remove(dropped.listingId)
            }
        }
        updateEwma(sample.unitPrice, now, prior)
        return true
    }

    fun estimate(nowTicks: Long): FairValueEstimate? =
        if (window.isEmpty()) null else computeEstimate(maxOf(nowTicks, latestObservedTick))

    fun looksLikeManipulationTrap(listing: Listing, unitPrice: Double): Boolean {
        if (window.isEmpty()) return false
        val sellerKey = listing.seller.trim().lowercase(Locale.ROOT)
        val sameSellerCount = if (sellerKey.isNotEmpty()) {
            window.count { it.seller.equals(sellerKey, ignoreCase = true) }
        } else {
            0
        }
        val minSeen = window.minOf { it.unitPrice }
        val maxSeen = window.maxOf { it.unitPrice }
        val wideSpread = minSeen > 0.0 && maxSeen / minSeen >= TRAP_SPREAD_RATIO
        return sameSellerCount >= 2 || (wideSpread && unitPrice >= minSeen)
    }

    fun snapshot(): FairValueSnapshot = FairValueSnapshot(
        itemId = item.id,
        ewma = ewma,
        samples = window.toList(),
        ewmaUpdatedTick = ewmaUpdatedTick,
    )

    fun restore(snapshot: FairValueSnapshot) {
        window.clear()
        seenIds.clear()
        val cap = options.windowSize.coerceAtLeast(4)
        for (sample in snapshot.samples.takeLast(cap)) {
            window.addLast(sample)
            if (sample.listingId.isNotEmpty()) seenIds.add(sample.listingId)
        }
        latestObservedTick = window.maxOfOrNull { it.observedAtTick } ?: 0L
        ewma = snapshot.ewma
        ewmaUpdatedTick = if (snapshot.ewmaUpdatedTick > 0L) snapshot.ewmaUpdatedTick else latestObservedTick
        initialized = window.isNotEmpty() && ewma > 0.0
        if (!initialized && window.isNotEmpty()) {
            ewma = weightedMedian(sellerRepresentatives(latestObservedTick).quotes)
            initialized = true
        }
    }

    private fun updateEwma(price: Double, nowTicks: Long, prior: FairValueEstimate?) {
        val reps = sellerRepresentatives(nowTicks)
        val med = weightedMedian(reps.quotes)
        if (!initialized || prior == null || !prior.isConfident) {
            ewma = med
            ewmaUpdatedTick = nowTicks
            initialized = true
            return
        }
        if (price > maxOf(prior.fairValue, med) * options.maxSpikeRatio) return
        val decayed = decayedEwmaAt(nowTicks, med)
        val lower = minOf(prior.bounds.lowerFence, med * (1.0 - MIN_SPREAD_RATIO)).coerceAtLeast(0.0)
        val upper = maxOf(prior.bounds.upperFence, med * (1.0 + MIN_SPREAD_RATIO))
        val clamped = price.coerceIn(lower, upper)
        val alpha = options.ewmaAlpha.coerceIn(0.05, 0.9)
        ewma = alpha * clamped + (1.0 - alpha) * decayed
        ewmaUpdatedTick = maxOf(ewmaUpdatedTick, nowTicks)
        if (reps.distinctSellers < options.minDistinctSellers) ewma = minOf(ewma, med)
    }

    private fun computeEstimate(nowTicks: Long): FairValueEstimate {
        val reps = sellerRepresentatives(nowTicks)
        val sorted = reps.quotes.sortedBy { it.price }
        val med = weightedPercentile(sorted, 0.5)
        val bounds = computeBounds(sorted, med)
        val currentEwma = if (initialized && ewma > 0.0) decayedEwmaAt(nowTicks, med) else med
        val confident = sorted.size >= options.minSamples &&
            reps.distinctSellers >= options.minDistinctSellers &&
            reps.freshSellers >= options.minDistinctSellers
        return FairValueEstimate(
            item = item,
            median = med,
            ewma = currentEwma,
            bounds = bounds,
            sampleCount = sorted.size,
            distinctSellers = reps.distinctSellers,
            isConfident = confident,
        )
    }

    private fun decayedEwmaAt(nowTicks: Long, med: Double): Double {
        val elapsed = (nowTicks - ewmaUpdatedTick).coerceAtLeast(0L)
        if (options.halfLifeTicks <= 0L || elapsed <= 0L) return ewma
        val decay = 1.0 - decayWeight(elapsed, options.halfLifeTicks)
        return ewma * (1.0 - decay) + med * decay
    }

    private fun sellerRepresentatives(nowTicks: Long): SellerSummary {
        val halfLife = options.halfLifeTicks
        val hasNamedSellers = window.any { it.seller.isNotBlank() }
        if (!hasNamedSellers) {
            val quotes = window.map {
                WeightedQuote(it.unitPrice, decayWeight(nowTicks - it.observedAtTick, halfLife))
            }
            val fresh = quotes.count { it.weight >= STALE_WEIGHT_FLOOR }
            return SellerSummary(capSingleSellerWeights(quotes), quotes.size, fresh)
        }
        val bySeller = LinkedHashMap<String, MutableList<WeightedQuote>>()
        for (sample in window) {
            val key = sample.seller.trim().lowercase(Locale.ROOT).ifEmpty { ANONYMOUS_SELLER }
            val weight = decayWeight(nowTicks - sample.observedAtTick, halfLife)
            bySeller.computeIfAbsent(key) { ArrayList() }.add(WeightedQuote(sample.unitPrice, weight))
        }
        val rawReps = bySeller.values.map { list ->
            WeightedQuote(weightedMedian(list), list.maxOf { it.weight })
        }
        val fresh = rawReps.count { it.weight >= STALE_WEIGHT_FLOOR }
        return SellerSummary(capSingleSellerWeights(rawReps), bySeller.size, fresh)
    }

    private fun computeBounds(sorted: List<WeightedQuote>, med: Double): PriceBounds {
        if (sorted.size < 4) {
            val margin = med * MIN_SPREAD_RATIO
            return PriceBounds((med - margin).coerceAtLeast(0.0), med + margin)
        }
        val q1 = weightedPercentile(sorted, 0.25)
        val q3 = weightedPercentile(sorted, 0.75)
        val iqr = (q3 - q1).coerceAtLeast(0.0)
        val margin = maxOf(iqr * options.iqrMultiplier, med * MIN_SPREAD_RATIO)
        return PriceBounds(
            lowerFence = (q1 - margin).coerceAtLeast(0.0),
            upperFence = q3 + margin,
        )
    }

    private data class SellerSummary(
        val quotes: List<WeightedQuote>,
        val distinctSellers: Int,
        val freshSellers: Int,
    )

    private companion object {
        const val ANONYMOUS_SELLER = "_anonymous"
        const val MIN_SPREAD_RATIO = 0.25
        const val TRAP_SPREAD_RATIO = 2.0
        const val STALE_WEIGHT_FLOOR = 0.05
        const val DEFAULT_VELOCITY_HALF_LIFE = 1_200L
        const val MIN_VELOCITY_SPAN_TICKS = 120L
        const val TICKS_PER_MINUTE = 1_200.0
        const val MIN_VELOCITY_SCORE = 0.05
        const val MAX_VELOCITY_SCORE = 2.0
    }
}
