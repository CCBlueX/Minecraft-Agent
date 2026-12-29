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
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Lifecycle state of an active player auction listing tracked by [AuctionBook].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class AuctionStatus {
    ACTIVE,
    EXPIRED,
    CANCELLED,
    SOLD,
}

/**
 * Why an active listing needs repricing or floor reclamation.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class RepriceReason {
    UNDERCUT,
    EXPIRED,
}

/**
 * One auction listing posted by the agent and tracked against the server's slot cap and expiry timer.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class TrackedAuction @JvmOverloads constructor(
    public val listingId: String,
    public val item: Item,
    public val quantity: Int,
    public val listPrice: Double,
    public val listedAtTick: Long,
    public val ttlTicks: Long = DEFAULT_TTL_TICKS,
    public val status: AuctionStatus = AuctionStatus.ACTIVE,
) {
    /**
     * Listed price per single item.
     */
    public val unitPrice: Double
        get() = if (quantity > 0) listPrice / quantity else listPrice

    /**
     * Whether this listing's lifetime has elapsed by [nowTicks] or was explicitly flagged expired.
     */
    public fun isExpired(nowTicks: Long): Boolean =
        status == AuctionStatus.EXPIRED || nowTicks - listedAtTick >= ttlTicks

    public companion object {
        public const val DEFAULT_TTL_TICKS: Long = 12_000L
    }
}

/**
 * Maintenance action recommended by [AuctionBook.evaluateRepricing] for an undercut or expired listing.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface AuctionAction {

    public val auction: TrackedAuction
    public val reason: RepriceReason

    /**
     * Cancel or reclaim [auction] and relist at [newPrice], beating [competingUnitPrice] above the direct-sell floor.
     *
     * @agent gemini-4-neon
     */
    public data class Reprice(
        override val auction: TrackedAuction,
        public val newPrice: Double,
        public val competingUnitPrice: Double,
        override val reason: RepriceReason,
    ) : AuctionAction

    /**
     * Reclaim [auction] and liquidate through instant `/sell` or buy orders because undercutting falls below
     * [floorRevenue].
     *
     * @agent gemini-4-neon
     */
    public data class ReclaimToFloor(
        override val auction: TrackedAuction,
        public val floorRevenue: Double,
        override val reason: RepriceReason,
    ) : AuctionAction
}

/**
 * Multi-trip delivery state for a partially filled player buy order.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PartialOrderProgress @JvmOverloads constructor(
    public val orderId: String,
    public val item: Item,
    public val unitPrice: Double,
    public val totalTarget: Int,
    public val delivered: Int = 0,
) {
    /**
     * Items still undelivered; never negative.
     */
    public val remaining: Int
        get() = (totalTarget - delivered).coerceAtLeast(0)

    /**
     * Whether the full target quantity has been delivered.
     */
    public val isComplete: Boolean
        get() = remaining == 0
}

/**
 * Proposed player buy order for raw inputs feeding a high-margin [ProfitChains] processing chain.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BuyOrderProposal(
    public val inputItem: Item,
    public val quantity: Int,
    public val bidUnitPrice: Double,
    public val outputItem: Item,
    public val expectedNetProfit: Double,
    public val margin: Double,
)

/**
 * Immutable persistence snapshot of [AuctionBook] active slots, partial buy-order progress, posted input orders and
 * realized counters for reconnect-resilient sessions.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AuctionBookSnapshot @JvmOverloads constructor(
    public val activeListings: List<TrackedAuction> = emptyList(),
    public val orders: List<PartialOrderProgress> = emptyList(),
    public val postedOrders: List<BuyOrderProposal> = emptyList(),
    public val realizedProfit: Double = 0.0,
    public val totalSales: Int = 0,
    public val totalReprices: Int = 0,
    public val totalFloorReclaims: Int = 0,
    public val totalOrdersClaimed: Int = 0,
)

internal fun evaluateInputOrderProposal(
    economy: Economy,
    input: Item,
    steps: List<ConversionStep>,
    spendable: Double,
    minMargin: Double,
    targetBatches: Int,
    fairValue: FairValueTracker? = null,
    exposure: ExposureLimits = ExposureLimits.UNLIMITED,
): BuyOrderProposal? {
    val probeQty = maxOf(9 * targetBatches.coerceAtLeast(1), 18)
    val chain = ProfitChains.bestChain(economy, input, probeQty, steps = steps)
        ?.takeIf { it.steps.isNotEmpty() && it.economics.inputConsumed > 0 }
        ?: return null
    val liquidity = if (chain.economics.channel == SaleChannel.AUCTION_HOUSE) {
        fairValue?.liquidity(chain.output)
    } else {
        null
    }
    if (!MarketExposure.passesVelocityFloor(chain.economics.channel, liquidity, exposure)) return null
    val netPerInput = chain.economics.expectedNetProfit / chain.economics.inputConsumed
    val directInput = Trading.directUnitPrice(economy, input)
    val competingOrder = Trading.bestOrderFor(economy, input, probeQty)?.unitPrice ?: 0.0
    val bidUnit = ceil(maxOf(directInput, competingOrder * 1.05, 1.0)).coerceAtLeast(1.0)
    val profitPerInput = netPerInput - bidUnit
    val margin = profitPerInput / bidUnit
    val maxAffordable = floor(spendable / bidUnit).toInt()
    val unitBatch = chain.steps.first().conversion.inputCount.coerceAtLeast(1)
    val qty = (minOf(chain.economics.inputConsumed, maxAffordable) / unitBatch) * unitBatch
    if (profitPerInput <= 0.0 || margin < minMargin || qty <= 0) return null
    return BuyOrderProposal(
        inputItem = input,
        quantity = qty,
        bidUnitPrice = bidUnit,
        outputItem = chain.output,
        expectedNetProfit = qty * profitPerInput,
        margin = margin,
    )
}

internal fun evaluateAuctionReprice(
    economy: Economy,
    auction: TrackedAuction,
    ownerName: String,
    nowTicks: Long,
    taxRate: Double,
    undercutRatio: Double,
    minListPrice: Double,
): AuctionAction? {
    val expired = auction.isExpired(nowTicks)
    val competingUnit = economy.listings
        .asSequence()
        .filter {
            it.source == ListingSource.AUCTION && !it.secondaryCurrency &&
                !it.stack.isEmpty && it.stack.item == auction.item && it.price > 0.0 &&
                it.id != auction.listingId &&
                (ownerName.isEmpty() || !it.seller.equals(ownerName, ignoreCase = true))
        }
        .minOfOrNull { it.price / it.stack.count }
    val undercut = competingUnit != null && competingUnit < auction.unitPrice - 1.0E-6
    if (!expired && !undercut) return null
    val reason = if (undercut) RepriceReason.UNDERCUT else RepriceReason.EXPIRED
    val baseTotal = competingUnit?.let { minOf(auction.listPrice, it * auction.quantity) } ?: auction.listPrice
    val rawTarget = floor(baseTotal * (1.0 - undercutRatio)).coerceAtLeast(1.0)
    val targetPrice = if (rawTarget >= baseTotal) floor(baseTotal - 1.0).coerceAtLeast(1.0) else rawTarget
    val floorRevenue = instantFloorRevenue(economy, auction.item, auction.quantity)
    if (targetPrice < minListPrice || targetPrice * (1.0 - taxRate) <= floorRevenue) {
        return AuctionAction.ReclaimToFloor(auction, floorRevenue, reason)
    }
    return AuctionAction.Reprice(auction, targetPrice, competingUnit ?: auction.unitPrice, reason)
}

private fun instantFloorRevenue(economy: Economy, item: Item, quantity: Int): Double {
    val directUnit = Trading.directUnitPrice(economy, item)
    val order = Trading.bestOrderFor(economy, item, quantity)
    if (order == null || order.unitPrice <= directUnit) return directUnit * quantity
    val filled = minOf(quantity, order.remaining)
    return filled * order.unitPrice + (quantity - filled) * directUnit
}
