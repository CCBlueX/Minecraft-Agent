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
 * Statistical parameters for rolling-window median + EWMA fair-value tracking and `/ah` sniping.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FairValueOptions @JvmOverloads constructor(
    public val windowSize: Int = 24,
    public val ewmaAlpha: Double = 0.25,
    public val minSamples: Int = 3,
    public val minDistinctSellers: Int = 3,
    public val iqrMultiplier: Double = 1.5,
    public val maxSpikeRatio: Double = 2.5,
    public val minSnipeMargin: Double = 0.20,
)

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
public data class FairValueSnapshot(
    public val itemId: String,
    public val ewma: Double,
    public val samples: List<FairValueSample>,
)

/**
 * Verified underpriced auction listing passing confidence, tax, liquidity and anti-manipulation checks.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SnipeOpportunity(
    public val listing: Listing,
    public val estimate: FairValueEstimate,
    public val expectedResalePrice: Double,
    public val expectedNetProfit: Double,
    public val margin: Double,
)
