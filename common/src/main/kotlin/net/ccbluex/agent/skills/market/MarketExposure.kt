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
 * Per-item and portfolio-wide bankroll concentration caps plus minimum auction fill-velocity threshold so trading
 * never locks the bankroll into slow or illiquid items.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ExposureLimits @JvmOverloads constructor(
    public val maxItemBankrollRatio: Double = 0.35,
    public val maxTotalBankrollRatio: Double = 0.75,
    public val minVelocityScore: Double = 0.15,
) {
    public companion object {
        /**
         * Permissive limits imposing no concentration cap or velocity floor.
         */
        @JvmField
        public val UNLIMITED: ExposureLimits = ExposureLimits(
            maxItemBankrollRatio = 1.0,
            maxTotalBankrollRatio = 1.0,
            minVelocityScore = 0.0,
        )
    }
}

/**
 * Bankroll concentration and fill-velocity helpers shared across [FairValueTracker], [ChainArbitrage] and
 * [AuctionBook].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object MarketExposure {

    private const val MIN_VELOCITY_MULTIPLIER = 0.05
    private const val MAX_VELOCITY_MULTIPLIER = 2.0

    /**
     * Computes currently committed capital per item across active `/ah` listings and open posted buy orders in [book].
     */
    @JvmStatic
    public fun committedByItem(book: AuctionBook): Map<Item, Double> {
        val committed = LinkedHashMap<Item, Double>()
        for (listing in book.activeListings) {
            committed.merge(listing.item, listing.listPrice.coerceAtLeast(0.0), Double::plus)
        }
        for (order in book.postedOrders) {
            val escrow = (order.quantity * order.bidUnitPrice).coerceAtLeast(0.0)
            committed.merge(order.inputItem, escrow, Double::plus)
        }
        return committed
    }

    /**
     * Total capital currently tied up across active listings and posted buy orders in [book].
     */
    @JvmStatic
    public fun totalCommitted(book: AuctionBook): Double = committedByItem(book).values.sum()

    /**
     * Maximum additional primary currency that may be deployed into [item] without breaching [reserveBalance],
     * [ExposureLimits.maxItemBankrollRatio], or [ExposureLimits.maxTotalBankrollRatio].
     */
    @JvmStatic
    @JvmOverloads
    public fun availableBudgetFor(
        item: Item,
        cashBalance: Double,
        reserveBalance: Double,
        committedByItem: Map<Item, Double> = emptyMap(),
        limits: ExposureLimits = ExposureLimits(),
    ): Double {
        val spendable = (cashBalance - reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0) return 0.0
        val totalCommitted = committedByItem.values.sum().coerceAtLeast(0.0)
        val totalEquity = (cashBalance.coerceAtLeast(0.0) + totalCommitted).coerceAtLeast(0.0)
        if (totalEquity <= 0.0) return 0.0
        val itemRatio = limits.maxItemBankrollRatio.coerceIn(0.0, 1.0)
        val totalRatio = limits.maxTotalBankrollRatio.coerceIn(0.0, 1.0)
        val itemRoom = (totalEquity * itemRatio - (committedByItem[item] ?: 0.0).coerceAtLeast(0.0))
            .coerceAtLeast(0.0)
        val totalRoom = (totalEquity * totalRatio - totalCommitted).coerceAtLeast(0.0)
        return minOf(spendable, itemRoom, totalRoom).coerceAtLeast(0.0)
    }

    /**
     * Scales raw `$/min` throughput by [LiquidityProfile.velocityScore] for auction-house exits while keeping instant
     * `/sell` and `/orders` channels unpenalized.
     */
    @JvmStatic
    public fun velocityAdjustedProfitPerMinute(
        rawProfitPerMinute: Double,
        channel: SaleChannel,
        liquidity: LiquidityProfile?,
    ): Double {
        if (channel != SaleChannel.AUCTION_HOUSE || liquidity == null) return rawProfitPerMinute
        val mult = liquidity.velocityScore.coerceIn(MIN_VELOCITY_MULTIPLIER, MAX_VELOCITY_MULTIPLIER)
        return rawProfitPerMinute * mult
    }

    /**
     * Whether an auction-house exit meets [limits]'s minimum velocity threshold given [liquidity].
     */
    @JvmStatic
    public fun passesVelocityFloor(
        channel: SaleChannel,
        liquidity: LiquidityProfile?,
        limits: ExposureLimits,
    ): Boolean {
        if (channel != SaleChannel.AUCTION_HOUSE || limits.minVelocityScore <= 0.0 || liquidity == null) return true
        return liquidity.velocityScore >= limits.minVelocityScore
    }
}
