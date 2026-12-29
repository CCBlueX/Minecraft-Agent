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
 * Manipulation-resistant, time-weighted fair-value tracker for player auction economies: collapses multi-listing spam
 * per seller, decays stale quotes by [FairValueOptions.halfLifeTicks] so sudden market crashes or surges adapt within
 * a few scans without letting any single seller hijack the baseline, clamps EWMA updates against spoof spikes, snipes
 * genuine underpriced listings once confidence is met, and rejects single-seller or spike manipulation traps.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class FairValueTracker @JvmOverloads constructor(
    public val options: FairValueOptions = FairValueOptions(),
) {

    private val books = LinkedHashMap<Item, FairValueBook>()
    private val rejectedBaitIds = LinkedHashSet<String>()
    private var clockTick: Long = 0L

    /**
     * Number of distinct items with at least one recorded market observation.
     */
    public val trackedItemCount: Int
        get() = books.size

    /**
     * Number of distinct suspicious bait or spoof-spike listings rejected so far.
     */
    public val rejectedBaitCount: Int
        get() = rejectedBaitIds.size

    /**
     * Advances the tracker's reference tick to [nowTicks] for half-life decay queries when no new listing arrives.
     */
    public fun advanceTo(nowTicks: Long) {
        if (nowTicks > clockTick) clockTick = nowTicks
    }

    /**
     * Records a completed sale or fill for [item] at [nowTicks] to strengthen its fill-velocity score.
     */
    @JvmOverloads
    public fun recordFill(item: Item, nowTicks: Long = -1L) {
        val tick = if (nowTicks >= 0L) effectiveTick(nowTicks) else clockTick
        val book = books.computeIfAbsent(item) { FairValueBook(it, options) }
        book.recordFill(tick)
    }

    /**
     * Observed liquidity and fill-velocity profile for [item] at [nowTicks].
     */
    @JvmOverloads
    public fun liquidity(item: Item, nowTicks: Long = -1L): LiquidityProfile {
        val book = books[item] ?: return LiquidityProfile(item, 0.0, 0, 0, 0.0)
        val tick = queryTick(nowTicks, book.latestObservedTick)
        return book.liquidity(tick)
    }

    /**
     * Records one primary-currency auction [listing] if not already observed; returns true when newly added.
     */
    @JvmOverloads
    public fun observeListing(listing: Listing, nowTicks: Long = 0L): Boolean {
        if (listing.source != ListingSource.AUCTION || listing.secondaryCurrency) return false
        if (listing.stack.isEmpty || listing.price <= 0.0) return false
        val unitPrice = listing.price / listing.stack.count
        if (!unitPrice.isFinite() || unitPrice <= 0.0) return false
        val tick = effectiveTick(nowTicks)
        val book = books.computeIfAbsent(listing.stack.item) { FairValueBook(it, options) }
        return book.add(FairValueSample(listing.id, unitPrice, listing.seller.trim(), tick))
    }

    /**
     * Records a batch of [listings], ordering non-duplicate auction quotes by unit price so initial spoofs cannot
     * bias cold-start baselines; returns how many new observations were recorded.
     */
    @JvmOverloads
    public fun observeAll(listings: Collection<Listing>, nowTicks: Long = 0L): Int {
        val tick = effectiveTick(nowTicks)
        var added = 0
        val auctionListings = listings
            .asSequence()
            .filter {
                it.source == ListingSource.AUCTION && !it.secondaryCurrency && !it.stack.isEmpty && it.price > 0.0
            }
            .sortedBy { it.price / it.stack.count }
        for (listing in auctionListings) {
            if (observeListing(listing, tick)) added++
        }
        return added
    }

    /**
     * Current time-weighted fair-value estimate for [item] at [nowTicks] (defaulting to the latest observed tick), or
     * null when no observations exist.
     */
    @JvmOverloads
    public fun estimate(item: Item, nowTicks: Long = -1L): FairValueEstimate? {
        val book = books[item] ?: return null
        val tick = queryTick(nowTicks, book.latestObservedTick)
        return book.estimate(tick)
    }

    /**
     * Whether [unitPrice] exceeds the item's upper IQR fence or spike multiple for a confident baseline.
     */
    @JvmOverloads
    public fun isSpoofSpike(item: Item, unitPrice: Double, nowTicks: Long = -1L): Boolean {
        val est = estimate(item, nowTicks) ?: return false
        if (!est.isConfident) return false
        return unitPrice > est.bounds.upperFence || unitPrice > est.fairValue * options.maxSpikeRatio
    }

    /**
     * Whether [listing] is overpriced relative to learned fair value (for guarding `/ah` purchases against bait).
     */
    @JvmOverloads
    public fun isListingOverpriced(
        listing: Listing,
        maxOverpayRatio: Double = 1.25,
        nowTicks: Long = -1L,
    ): Boolean {
        if (listing.source != ListingSource.AUCTION || listing.stack.isEmpty || listing.price <= 0.0) return false
        val unitPrice = listing.price / listing.stack.count
        val est = estimate(listing.stack.item, nowTicks) ?: return false
        if (!est.isConfident) return false
        return unitPrice > est.fairValue * maxOverpayRatio.coerceAtLeast(1.0)
    }

    /**
     * Evaluates a single [listing] as a fair-value snipe opportunity; returns null when confidence, liquidity,
     * shop-ceiling, velocity, margin or profit gates are not met.
     */
    @JvmOverloads
    public fun evaluateSnipe(
        listing: Listing,
        economy: Economy,
        spendable: Double,
        taxRate: Double = 0.05,
        undercutRatio: Double = 0.05,
        minProfit: Double = 50.0,
        ownerName: String = "",
        exposure: ExposureLimits = ExposureLimits.UNLIMITED,
        committedByItem: Map<Item, Double> = emptyMap(),
    ): SnipeOpportunity? {
        val item = listing.stack.item
        val itemBudget = if (exposure == ExposureLimits.UNLIMITED && committedByItem.isEmpty()) {
            spendable
        } else {
            minOf(
                spendable,
                MarketExposure.availableBudgetFor(item, economy.balance, 0.0, committedByItem, exposure),
            )
        }
        if (!isBasicSnipeCandidate(listing, itemBudget, ownerName)) return null
        val unitPrice = listing.price / listing.stack.count
        val book = books[item]
        val tick = queryTick(-1L, book?.latestObservedTick ?: 0L)
        val est = book?.estimate(tick)
        if (est == null || !est.isConfident) {
            if (book != null && book.looksLikeManipulationTrap(listing, unitPrice)) {
                rejectedBaitIds += listing.id
            }
            return null
        }
        if (isSpoofOrBait(est, unitPrice)) {
            rejectedBaitIds += listing.id
            return null
        }
        val liq = book.liquidity(tick)
        if (!MarketExposure.passesVelocityFloor(SaleChannel.AUCTION_HOUSE, liq, exposure)) return null
        val shopUnit = cheapestShopUnit(economy, item)
        if (shopUnit != null && unitPrice >= shopUnit) {
            rejectedBaitIds += listing.id
            return null
        }
        val effectiveFair = shopUnit?.let { minOf(est.fairValue, it) } ?: est.fairValue
        val clampedTax = taxRate.coerceIn(0.0, 0.9)
        val clampedUndercut = undercutRatio.coerceIn(0.0, 0.5)
        val resaleUnit = effectiveFair * (1.0 - clampedUndercut)
        val netResaleUnit = resaleUnit * (1.0 - clampedTax)
        val expectedNetProfit = (netResaleUnit - unitPrice) * listing.stack.count
        val margin = (netResaleUnit - unitPrice) / unitPrice
        if (expectedNetProfit < minProfit || margin < options.minSnipeMargin) return null
        return SnipeOpportunity(
            listing = listing,
            estimate = est,
            expectedResalePrice = resaleUnit * listing.stack.count,
            expectedNetProfit = expectedNetProfit,
            margin = margin,
            velocityScore = liq.velocityScore,
        )
    }

    /**
     * Observes [economy]'s current auction listings at [nowTicks] and returns all verified snipe opportunities sorted
     * by velocity-weighted expected profit descending while keeping [reserveBalance] and [exposure] caps intact.
     */
    @JvmOverloads
    public fun bestSnipes(
        economy: Economy,
        reserveBalance: Double = 0.0,
        taxRate: Double = 0.05,
        undercutRatio: Double = 0.05,
        minProfit: Double = 50.0,
        ownerName: String = "",
        nowTicks: Long = -1L,
        exposure: ExposureLimits = ExposureLimits.UNLIMITED,
        committedByItem: Map<Item, Double> = emptyMap(),
    ): List<SnipeOpportunity> {
        val observeTick = if (nowTicks >= 0L) nowTicks else 0L
        observeAll(economy.listings, observeTick)
        if (nowTicks >= 0L) advanceTo(nowTicks)
        val spendable = (economy.balance - reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0) return emptyList()
        return economy.listings
            .mapNotNull { listing ->
                evaluateSnipe(
                    listing = listing,
                    economy = economy,
                    spendable = spendable,
                    taxRate = taxRate,
                    undercutRatio = undercutRatio,
                    minProfit = minProfit,
                    ownerName = ownerName,
                    exposure = exposure,
                    committedByItem = committedByItem,
                )
            }
            .sortedWith(
                compareByDescending<SnipeOpportunity> { it.velocityAdjustedProfit }
                    .thenByDescending { it.expectedNetProfit }
                    .thenByDescending { it.margin },
            )
    }

    /**
     * Captures an immutable snapshot of all learned per-item fair-value baselines for session persistence.
     */
    public fun snapshot(): List<FairValueSnapshot> = books.values.map { it.snapshot() }

    /**
     * Restores learned fair-value baselines from [snapshots], replacing prior state cleanly.
     */
    public fun restore(snapshots: Collection<FairValueSnapshot>) {
        books.clear()
        clockTick = 0L
        for (snap in snapshots) {
            if (snap.samples.isEmpty()) continue
            val item = Item.of(snap.itemId)
            val book = FairValueBook(item, options)
            book.restore(snap)
            books[item] = book
            clockTick = maxOf(clockTick, book.latestObservedTick)
        }
    }

    private fun effectiveTick(nowTicks: Long): Long {
        if (nowTicks > 0L) {
            if (nowTicks > clockTick) clockTick = nowTicks
            return nowTicks
        }
        return clockTick
    }

    private fun queryTick(nowTicks: Long, bookLatest: Long): Long =
        if (nowTicks >= 0L) maxOf(nowTicks, bookLatest) else maxOf(clockTick, bookLatest)

    private fun isBasicSnipeCandidate(listing: Listing, spendable: Double, ownerName: String): Boolean {
        if (listing.source != ListingSource.AUCTION || listing.secondaryCurrency) return false
        if (listing.stack.isEmpty || listing.price <= 0.0 || listing.price > spendable) return false
        return ownerName.isEmpty() || !listing.seller.equals(ownerName, ignoreCase = true)
    }

    private fun isSpoofOrBait(est: FairValueEstimate, unitPrice: Double): Boolean =
        unitPrice > est.bounds.upperFence ||
            unitPrice > est.fairValue * options.maxSpikeRatio ||
            unitPrice > est.fairValue * BAIT_OVERPAY_RATIO

    private fun cheapestShopUnit(economy: Economy, item: Item): Double? = economy.listings
        .asSequence()
        .filter {
            it.source == ListingSource.SHOP && !it.secondaryCurrency &&
                !it.stack.isEmpty && it.stack.item == item && it.price > 0.0
        }
        .minOfOrNull { it.price / it.stack.count }

    private companion object {
        const val BAIT_OVERPAY_RATIO = 1.15
    }
}
