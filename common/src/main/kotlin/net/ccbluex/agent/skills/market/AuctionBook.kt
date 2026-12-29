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
import java.util.Locale
import kotlin.math.abs

/**
 * Tracks active `/ah` listings against a per-player slot cap, reacts to realized sales, detects undercut or expired
 * listings for repricing (stopping cleanly at the direct `/sell` floor), tracks partial buy-order fills across
 * multiple inventory trips, and proposes raw-input buy orders when [ProfitChains] finds high-margin processing
 * arbitrage.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class AuctionBook @JvmOverloads constructor(
    public val maxAuctionSlots: Int = 5,
    public val defaultTtlTicks: Long = TrackedAuction.DEFAULT_TTL_TICKS,
    public val ownerName: String = "",
) {

    private val listings = ArrayList<TrackedAuction>()
    private val orders = LinkedHashMap<String, PartialOrderProgress>()
    private val posted = ArrayList<BuyOrderProposal>()
    private var nextId = 1

    /**
     * Snapshot of currently tracked active or awaiting-reclaim auction listings.
     */
    public val activeListings: List<TrackedAuction> get() = listings.toList()

    /**
     * Number of auction slots currently occupied.
     */
    public val activeCount: Int get() = listings.size

    /**
     * Remaining free auction slots under [maxAuctionSlots].
     */
    public val freeSlots: Int get() = (maxAuctionSlots - listings.size).coerceAtLeast(0)

    /**
     * Whether another auction listing can be posted without exceeding [maxAuctionSlots].
     */
    public val hasFreeSlot: Boolean get() = listings.size < maxAuctionSlots

    /**
     * Cumulative realized currency credited from completed auction sales.
     */
    public var realizedProfit: Double = 0.0
        private set

    /**
     * Number of tracked listings freed by completed sales.
     */
    public var totalSales: Int = 0
        private set

    /**
     * Number of tracked listings repriced after being undercut or expiring.
     */
    public var totalReprices: Int = 0
        private set

    /**
     * Number of tracked listings reclaimed to sell directly because undercutting hit the floor.
     */
    public var totalFloorReclaims: Int = 0
        private set

    /**
     * Number of self-posted raw-input buy orders claimed after filling.
     */
    public var totalOrdersClaimed: Int = 0
        private set

    /**
     * Snapshot of tracked incomplete partial buy-order deliveries.
     */
    public val activeOrders: List<PartialOrderProgress> get() = orders.values.filter { !it.isComplete }

    /**
     * Snapshot of player buy orders already posted for processing inputs.
     */
    public val postedOrders: List<BuyOrderProposal> get() = posted.toList()

    /**
     * Records a newly listed auction when a slot is free; returns null when at [maxAuctionSlots] or invalid.
     */
    @JvmOverloads
    public fun recordListed(
        item: Item,
        quantity: Int,
        listPrice: Double,
        nowTicks: Long,
        listingId: String? = null,
        ttlTicks: Long = defaultTtlTicks,
    ): TrackedAuction? {
        if (!hasFreeSlot || quantity <= 0 || listPrice <= 0.0) return null
        val id = listingId ?: "own-ah-${nextId++}"
        val entry = TrackedAuction(id, item, quantity, listPrice, nowTicks, ttlTicks.coerceAtLeast(1L))
        listings += entry
        return entry
    }

    /**
     * Reacts to a completed sale event of [amount] on [channel]: frees the matching auction slot and credits
     * [realizedProfit] when the sale came from the auction house. Returns the sold [TrackedAuction], or null.
     */
    @JvmOverloads
    public fun recordSale(
        amount: Double,
        channel: String,
        taxRate: Double = 0.05,
        item: Item? = null,
    ): TrackedAuction? {
        if (amount <= 0.0) return null
        val lower = channel.lowercase(Locale.ROOT)
        val isAuctionChannel = "auction" in lower || "ah" in lower || "listing" in lower
        if (!isAuctionChannel && item == null) return null
        val candidates = if (item != null) listings.filter { it.item == item } else listings
        val matched = candidates.minByOrNull { listing ->
            val net = listing.listPrice * (1.0 - taxRate.coerceIn(0.0, 0.9))
            minOf(abs(net - amount), abs(listing.listPrice - amount))
        } ?: return null
        listings.remove(matched)
        realizedProfit += amount
        totalSales++
        return matched.copy(status = AuctionStatus.SOLD)
    }

    /**
     * Flags the oldest active listing as expired after receiving an auction-expiry server message.
     */
    public fun markOldestExpired(): TrackedAuction? {
        val index = listings.indexOfFirst { it.status == AuctionStatus.ACTIVE }
        if (index < 0) return null
        val updated = listings[index].copy(status = AuctionStatus.EXPIRED)
        listings[index] = updated
        return updated
    }

    /**
     * Removes [listingId] when cancelled or reclaimed from the auction house without relisting.
     */
    public fun markReclaimed(listingId: String): TrackedAuction? {
        val index = listings.indexOfFirst { it.listingId == listingId }
        if (index < 0) return null
        return listings.removeAt(index).copy(status = AuctionStatus.CANCELLED)
    }

    /**
     * Removes [listingId] after reclaiming to sell through direct `/sell` or buy orders at the floor.
     */
    public fun markFloorReclaimed(listingId: String): TrackedAuction? {
        val removed = markReclaimed(listingId) ?: return null
        totalFloorReclaims++
        return removed
    }

    /**
     * Replaces [oldListingId] with a newly repriced listing at [newPrice], freeing the old slot cleanly.
     */
    @JvmOverloads
    public fun markRepriced(
        oldListingId: String,
        newPrice: Double,
        nowTicks: Long,
        newListingId: String? = null,
        newQuantity: Int = -1,
    ): TrackedAuction? {
        val old = markReclaimed(oldListingId) ?: return null
        val qty = if (newQuantity > 0) newQuantity else old.quantity
        val relisted = recordListed(
            item = old.item,
            quantity = qty,
            listPrice = newPrice,
            nowTicks = nowTicks,
            listingId = newListingId,
            ttlTicks = old.ttlTicks,
        ) ?: return null
        totalReprices++
        return relisted
    }

    /**
     * Evaluates every active listing against [economy]'s competing auction listings and [nowTicks]: emits
     * [AuctionAction.Reprice] when undercut or expired above the direct-sell/buy-order floor, or
     * [AuctionAction.ReclaimToFloor] when undercutting would fall to or below instant liquidation value.
     */
    @JvmOverloads
    public fun evaluateRepricing(
        economy: Economy,
        nowTicks: Long,
        taxRate: Double = 0.05,
        undercutRatio: Double = 0.05,
        minListPrice: Double = 1.0,
    ): List<AuctionAction> {
        val clampedTax = taxRate.coerceIn(0.0, 0.9)
        val clampedUndercut = undercutRatio.coerceIn(0.0, 0.5)
        return listings.mapNotNull { auction ->
            evaluateAuctionReprice(
                economy = economy,
                auction = auction,
                ownerName = ownerName,
                nowTicks = nowTicks,
                taxRate = clampedTax,
                undercutRatio = clampedUndercut,
                minListPrice = minListPrice,
            )
        }
    }

    /**
     * Registers or refreshes tracking for [order] without discarding already delivered progress.
     */
    public fun trackOrder(order: BuyOrder): PartialOrderProgress {
        val existing = orders[order.id]
        if (existing != null) {
            val syncedRemaining = minOf(existing.remaining, order.remaining.coerceAtLeast(0))
            val updated = existing.copy(
                unitPrice = order.unitPrice,
                delivered = (existing.totalTarget - syncedRemaining).coerceAtLeast(existing.delivered),
            )
            orders[order.id] = updated
            return updated
        }
        val created = PartialOrderProgress(
            orderId = order.id,
            item = order.item,
            unitPrice = order.unitPrice,
            totalTarget = order.remaining.coerceAtLeast(0),
            delivered = 0,
        )
        orders[order.id] = created
        return created
    }

    /**
     * Records [delivered] items delivered into [order] on one inventory trip; retains completed progress at zero
     * remaining so stale cached snapshots of [order] never re-trigger deliveries.
     */
    public fun recordOrderDelivery(order: BuyOrder, delivered: Int): PartialOrderProgress {
        val current = trackOrder(order)
        val added = delivered.coerceIn(0, current.remaining)
        val updated = current.copy(delivered = current.delivered + added)
        orders[order.id] = updated
        return updated
    }

    /**
     * Exact remaining item count needed for [order], capped by tracked partial-delivery progress so multi-trip runs
     * never over-buy or over-withdraw items.
     */
    public fun remainingFor(order: BuyOrder): Int {
        val tracked = orders[order.id] ?: return order.remaining.coerceAtLeast(0)
        return minOf(tracked.remaining, order.remaining.coerceAtLeast(0))
    }

    /**
     * Exact item count to pull or carry on the next delivery trip for [order], bounded by [carryCapacity].
     */
    public fun nextTripQuantity(order: BuyOrder, carryCapacity: Int): Int =
        minOf(remainingFor(order), carryCapacity.coerceAtLeast(0))

    /**
     * Returns all partially delivered orders that still have undelivered items remaining.
     */
    public fun activeIncompleteOrders(): List<PartialOrderProgress> =
        orders.values.filter { !it.isComplete }

    /**
     * Evaluates raw [candidates] through [ProfitChains] and proposes a player buy order for the highest-profit raw
     * processing input whose post-processing margin clears [minMargin] within [reserveBalance] and [exposure] caps.
     */
    @JvmOverloads
    public fun proposeInputBuyOrder(
        economy: Economy,
        candidates: Collection<Item>,
        reserveBalance: Double = 0.0,
        minMargin: Double = 0.25,
        maxPostedOrders: Int = 2,
        targetBatches: Int = 4,
        exposure: ExposureLimits = ExposureLimits.UNLIMITED,
        fairValue: FairValueTracker? = null,
    ): BuyOrderProposal? {
        if (posted.size >= maxPostedOrders) return null
        val committed = MarketExposure.committedByItem(this)
        val steps = ProfitChains.catalogFor(economy)
        val postedItems = posted.map { it.inputItem }.toHashSet()
        return candidates
            .asSequence()
            .filter { it !in postedItems }
            .mapNotNull { input ->
                val budget = MarketExposure.availableBudgetFor(
                    input,
                    economy.balance,
                    reserveBalance,
                    committed,
                    exposure,
                )
                if (budget <= 0.0) return@mapNotNull null
                evaluateInputOrderProposal(
                    economy,
                    input,
                    steps,
                    budget,
                    minMargin,
                    targetBatches,
                    fairValue,
                    exposure,
                )
            }
            .maxByOrNull { it.expectedNetProfit }
    }

    /**
     * Records a posted raw-input buy order so duplicate orders are not spammed.
     */
    public fun recordPostedOrder(proposal: BuyOrderProposal) {
        posted += proposal
    }

    /**
     * Marks a filled posted raw-input buy order for [inputItem] as claimed and removes it from [postedOrders] so the
     * next processing cycle can post fresh orders cleanly.
     */
    public fun markPostedOrderClaimed(inputItem: Item): BuyOrderProposal? {
        val index = posted.indexOfFirst { it.inputItem == inputItem }
        if (index < 0) return null
        totalOrdersClaimed++
        return posted.removeAt(index)
    }

    /**
     * Captures an immutable [AuctionBookSnapshot] of active listings, all tracked order progress (including finished
     * entries), posted input orders and cumulative counters.
     */
    public fun snapshot(): AuctionBookSnapshot = AuctionBookSnapshot(
        activeListings = listings.toList(),
        orders = orders.values.toList(),
        postedOrders = posted.toList(),
        realizedProfit = realizedProfit,
        totalSales = totalSales,
        totalReprices = totalReprices,
        totalFloorReclaims = totalFloorReclaims,
        totalOrdersClaimed = totalOrdersClaimed,
    )

    /**
     * Restores active listings, partial order progress, posted orders and counters from [snapshot], replacing prior
     * state and advancing the local id sequence past restored listings to prevent duplicate ids.
     */
    public fun restore(snapshot: AuctionBookSnapshot) {
        listings.clear()
        val seenIds = HashSet<String>()
        for (entry in snapshot.activeListings) {
            if (listings.size >= maxAuctionSlots) break
            if (seenIds.add(entry.listingId)) listings += entry
        }
        orders.clear()
        for (progress in snapshot.orders) {
            orders[progress.orderId] = progress
        }
        posted.clear()
        posted += snapshot.postedOrders
        realizedProfit = snapshot.realizedProfit
        totalSales = snapshot.totalSales
        totalReprices = snapshot.totalReprices
        totalFloorReclaims = snapshot.totalFloorReclaims
        totalOrdersClaimed = snapshot.totalOrdersClaimed
        val maxSuffix = listings
            .mapNotNull { it.listingId.removePrefix("own-ah-").toIntOrNull() }
            .maxOrNull() ?: 0
        nextId = maxOf(nextId, maxSuffix + 1, listings.size + 1)
    }
}
