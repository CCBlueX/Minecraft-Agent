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
import kotlin.math.pow

/**
 * Outlier-rejection thresholds for Tukey IQR fences and single-quote spike clamping.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FairValueFenceOptions @JvmOverloads constructor(
    public val iqrMultiplier: Double = 1.5,
    public val maxSpikeRatio: Double = 2.5,
)

/**
 * Statistical parameters for time-weighted rolling-window median + EWMA fair-value tracking and `/ah` sniping.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FairValueOptions @JvmOverloads constructor(
    public val windowSize: Int = 24,
    public val ewmaAlpha: Double = 0.25,
    public val minSamples: Int = 3,
    public val minDistinctSellers: Int = 3,
    public val minSnipeMargin: Double = 0.20,
    public val halfLifeTicks: Long = DEFAULT_HALF_LIFE_TICKS,
    public val fence: FairValueFenceOptions = FairValueFenceOptions(),
) {
    /**
     * Tukey IQR multiplier applied around the weighted quartiles.
     */
    public val iqrMultiplier: Double
        get() = fence.iqrMultiplier

    /**
     * Maximum price multiple above fair value before a quote is clamped as a spoof spike.
     */
    public val maxSpikeRatio: Double
        get() = fence.maxSpikeRatio

    public companion object {
        public const val DEFAULT_HALF_LIFE_TICKS: Long = 6_000L
    }
}

/**
 * Tukey IQR outlier bounds around an item's rolling fair-value distribution.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PriceBounds(
    public val lowerFence: Double,
    public val upperFence: Double,
)

/**
 * Single deduplicated unit-price observation captured from an auction listing.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FairValueSample @JvmOverloads constructor(
    public val listingId: String,
    public val unitPrice: Double,
    public val seller: String = "",
    public val observedAtTick: Long = 0L,
)

/**
 * Robust fair-value estimate combining seller-deduplicated rolling median, IQR-clamped EWMA and sample confidence.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FairValueEstimate(
    public val item: Item,
    public val median: Double,
    public val ewma: Double,
    public val bounds: PriceBounds,
    public val sampleCount: Int,
    public val distinctSellers: Int,
    public val isConfident: Boolean,
) {
    /**
     * Conservative fair unit value (`min(median, ewma)`) so upward spoof spikes never inflate buy ceilings.
     */
    public val fairValue: Double
        get() = minOf(median, ewma)
}

/**
 * Immutable persistence record for one item's learned fair-value history across reconnects.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FairValueSnapshot @JvmOverloads constructor(
    public val itemId: String,
    public val ewma: Double,
    public val samples: List<FairValueSample>,
    public val ewmaUpdatedTick: Long = 0L,
)

/**
 * Observed auction liquidity and fill-velocity profile for one [item], used to rank fast-moving flips above slow
 * illiquid inventory.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class LiquidityProfile @JvmOverloads constructor(
    public val item: Item,
    public val observationsPerMinute: Double,
    public val distinctSellers: Int,
    public val fillsRecorded: Int = 0,
    public val velocityScore: Double = 1.0,
)

/**
 * Verified underpriced auction listing passing confidence, tax, liquidity and anti-manipulation checks.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SnipeOpportunity @JvmOverloads constructor(
    public val listing: Listing,
    public val estimate: FairValueEstimate,
    public val expectedResalePrice: Double,
    public val expectedNetProfit: Double,
    public val margin: Double,
    public val velocityScore: Double = 1.0,
) {
    /**
     * Velocity-weighted expected profit (`expectedNetProfit * velocityScore`) for ranking fast-clearing snipes first.
     */
    public val velocityAdjustedProfit: Double
        get() = expectedNetProfit * velocityScore.coerceAtLeast(0.0)
}

/**
 * @agent gemini-4-neon
 */
internal data class WeightedQuote(
    val price: Double,
    val weight: Double,
)

/**
 * @agent gemini-4-neon
 */
internal fun decayWeight(ageTicks: Long, halfLifeTicks: Long): Double {
    if (halfLifeTicks <= 0L || ageTicks <= 0L) return 1.0
    return 2.0.pow(-ageTicks.toDouble() / halfLifeTicks.toDouble())
}

/**
 * @agent gemini-4-neon
 */
internal fun capSingleSellerWeights(quotes: List<WeightedQuote>): List<WeightedQuote> {
    if (quotes.size < 2) return quotes
    val total = quotes.sumOf { it.weight }
    if (total <= 0.0) return quotes
    return quotes.map { quote ->
        val others = (total - quote.weight).coerceAtLeast(0.0)
        val maxAllowed = others * MAX_SINGLE_SELLER_SHARE_RATIO
        if (others > 0.0 && quote.weight > maxAllowed) quote.copy(weight = maxAllowed) else quote
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun weightedMedian(quotes: List<WeightedQuote>): Double =
    weightedPercentile(quotes.sortedBy { it.price }, 0.5)

/**
 * @agent gemini-4-neon
 */
internal fun weightedPercentile(sorted: List<WeightedQuote>, p: Double): Double {
    if (sorted.isEmpty()) return 0.0
    if (sorted.size == 1) return sorted[0].price
    val total = sorted.sumOf { it.weight }
    if (total <= 0.0) return sorted[sorted.size / 2].price
    var prevCenter = 0.0
    var prevPrice = sorted[0].price
    var cumulative = 0.0
    for (i in sorted.indices) {
        val w = sorted[i].weight.coerceAtLeast(0.0)
        val center = (cumulative + w * 0.5) / total
        cumulative += w
        if (i == 0) {
            if (p <= center) return sorted[0].price
            prevCenter = center
            prevPrice = sorted[0].price
            continue
        }
        if (p <= center) {
            val span = (center - prevCenter).coerceAtLeast(1.0E-12)
            val frac = ((p - prevCenter) / span).coerceIn(0.0, 1.0)
            return prevPrice + (sorted[i].price - prevPrice) * frac
        }
        prevCenter = center
        prevPrice = sorted[i].price
    }
    return sorted.last().price
}

private const val MAX_SINGLE_SELLER_SHARE_RATIO = 0.45
