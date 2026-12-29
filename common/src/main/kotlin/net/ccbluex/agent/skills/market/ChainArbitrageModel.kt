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
 * Cost components deducted from a cross-item spread arbitrage plan.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ArbitrageCosts @JvmOverloads constructor(
    public val purchaseCost: Double,
    public val processingCost: Double = 0.0,
    public val auctionFee: Double = 0.0,
) {
    /**
     * Combined purchase, fuel/processing and auction-tax expenditure.
     */
    public val totalCost: Double
        get() = purchaseCost + processingCost + auctionFee
}

/**
 * Quantitative profit, fee, tick duration and `$/min` throughput breakdown of a [ChainArbitragePlan].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ArbitrageEconomics(
    public val costs: ArbitrageCosts,
    public val grossRevenue: Double,
    public val expectedNetProfit: Double,
    public val totalTicks: Int,
    public val profitPerMinute: Double,
    public val channel: SaleChannel,
) {
    /**
     * Net return on invested purchase + processing capital.
     */
    public val margin: Double
        get() {
            val capital = costs.purchaseCost + costs.processingCost
            return if (capital > 0.0) expectedNetProfit / capital else 0.0
        }
}

/**
 * Budget, margin, fee, exposure and search-depth parameters for [ChainArbitrage].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ArbitrageOptions @JvmOverloads constructor(
    public val reserveBalance: Double = 0.0,
    public val minMargin: Double = 0.15,
    public val minProfit: Double = 25.0,
    public val auctionTaxRate: Double = 0.05,
    public val auctionUndercutRatio: Double = 0.05,
    public val maxDepth: Int = 3,
    public val allowAuctionExit: Boolean = true,
    public val exposure: ExposureLimits = ExposureLimits.UNLIMITED,
)

/**
 * Cross-item spread arbitrage plan: buys [listing], processes it through [steps] into [outputQuantity] of [output],
 * and liquidates via [ArbitrageEconomics.channel] (`/orders`, `/sell` with category multiplier, or `/ah`).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ChainArbitragePlan @JvmOverloads constructor(
    public val listing: Listing,
    public val steps: List<ConversionStep>,
    public val output: Item,
    public val outputQuantity: Int,
    public val economics: ArbitrageEconomics,
    public val exitOrder: BuyOrder? = null,
    public val exitAuctionPrice: Double? = null,
)

/**
 * Head-to-head comparison between an instant same-item flip and a cross-item processing arbitrage spread.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface ArbitrageChoice {

    /**
     * Net profit per minute (`$/min`) earned by this opportunity.
     */
    public val profitPerMinute: Double

    /**
     * Expected net profit in primary currency.
     */
    public val expectedNetProfit: Double

    /**
     * Immediate same-item buy-to-order flip.
     *
     * @agent gemini-4-neon
     */
    public data class DirectFlip(
        public val flip: TradePlan.Flip,
        override val profitPerMinute: Double,
    ) : ArbitrageChoice {
        override val expectedNetProfit: Double get() = flip.expectedProfit
    }

    /**
     * Cross-item buy -> craft/smelt/smoke -> sell spread arbitrage.
     *
     * @agent gemini-4-neon
     */
    public data class ChainSpread(
        public val plan: ChainArbitragePlan,
    ) : ArbitrageChoice {
        override val profitPerMinute: Double get() = plan.economics.profitPerMinute
        override val expectedNetProfit: Double get() = plan.economics.expectedNetProfit
    }
}
