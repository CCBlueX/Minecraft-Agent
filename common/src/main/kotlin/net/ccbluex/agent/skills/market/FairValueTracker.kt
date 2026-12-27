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

/**
 * Manipulation-resistant fair-value tracker for player auction economies: collapses multi-listing spam per seller,
 * computes rolling-window median and IQR outlier fences, clamps EWMA updates against spoof spikes, snipes genuine
 * underpriced listings once confidence is met, and rejects single-seller or spike manipulation traps.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class FairValueTracker @JvmOverloads constructor(
    public val options: FairValueOptions = FairValueOptions(),
) {

    private val books = LinkedHashMap<Item, ItemBook>()
    private val rejectedBaitIds = LinkedHashSet<String>()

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
     * Records one primary-currency auction [listing] if not already observed; returns true when newly added.
     */
    @JvmOverloads
    public fun observeListing(listing: Listing, nowTicks: Long = 0L): Boolean {
        if (listing.source != ListingSource.AUCTION || listing.secondaryCurrency) return false
        if (listing.stack.isEmpty || listing.price <= 0.0) return false
        val unitPrice = listing.price / listing.stack.count
        if (!unitPrice.isFinite() || unitPrice <= 0.0) return false
        val book = books.computeIfAbsent(listing.stack.item) { ItemBook(it, options) }
        return book.add(FairValueSample(listing.id, unitPrice, listing.seller.trim(), nowTicks))
    }

    /**
     * Records a batch of [listings], ordering non-duplicate auction quotes by unit price so initial spoofs cannot
     * bias cold-start baselines; returns how many new observations were recorded.
     */
    @JvmOverloads
    public fun observeAll(listings: Collection<Listing>, nowTicks: Long = 0L): Int {
        var added = 0
        val auctionListings = listings
            .asSequence()
            .filter {
                it.source == ListingSource.AUCTION && !it.secondaryCurrency && !it.stack.isEmpty && it.price > 0.0
            }
            .sortedBy { it.price / it.stack.count }
        for (listing in auctionListings) {
            if (observeListing(listing, nowTicks)) added++
        }
        return added
    }

    /**
     * Current fair-value estimate for [item], or null when no observations exist.
     */
    public fun estimate(item: Item): FairValueEstimate? = books[item]?.estimate()

    /**
     * Whether [unitPrice] exceeds the item's upper IQR fence or spike multiple for a confident baseline.
     */
    public fun isSpoofSpike(item: Item, unitPrice: Double): Boolean {
        val est = estimate(item) ?: return false
        if (!est.isConfident) return false
        return unitPrice > est.bounds.upperFence || unitPrice > est.fairValue * options.maxSpikeRatio
    }

    /**
     * Whether [listing] is overpriced relative to learned fair value (for guarding `/ah` purchases against bait).
     */
    @JvmOverloads
    public fun isListingOverpriced(listing: Listing, maxOverpayRatio: Double = 1.25): Boolean {
        if (listing.source != ListingSource.AUCTION || listing.stack.isEmpty || listing.price <= 0.0) return false
        val unitPrice = listing.price / listing.stack.count
        val est = estimate(listing.stack.item) ?: return false
        if (!est.isConfident) return false
        return unitPrice > est.fairValue * maxOverpayRatio.coerceAtLeast(1.0)
    }

    /**
     * Evaluates a single [listing] as a fair-value snipe opportunity; returns null when confidence, liquidity,
     * shop-ceiling, margin or profit gates are not met.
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
    ): SnipeOpportunity? {
        if (!isBasicSnipeCandidate(listing, spendable, ownerName)) return null
        val item = listing.stack.item
        val unitPrice = listing.price / listing.stack.count
        val book = books[item]
        val est = book?.estimate()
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
        )
    }

    /**
     * Observes [economy]'s current auction listings and returns all verified snipe opportunities sorted by expected
     * net profit descending while keeping [reserveBalance] untouched.
     */
    @JvmOverloads
    public fun bestSnipes(
        economy: Economy,
        reserveBalance: Double = 0.0,
        taxRate: Double = 0.05,
        undercutRatio: Double = 0.05,
        minProfit: Double = 50.0,
        ownerName: String = "",
    ): List<SnipeOpportunity> {
        observeAll(economy.listings)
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
                )
            }
            .sortedWith(
                compareByDescending<SnipeOpportunity> { it.expectedNetProfit }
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
        for (snap in snapshots) {
            if (snap.samples.isEmpty()) continue
            val item = Item.of(snap.itemId)
            val book = ItemBook(item, options)
            book.restore(snap)
            books[item] = book
        }
    }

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

    private class ItemBook(
        private val item: Item,
        private val options: FairValueOptions,
    ) {
        private val window = ArrayDeque<FairValueSample>()
        private val seenIds = HashSet<String>()
        private var ewma: Double = 0.0
        private var initialized = false

        fun add(sample: FairValueSample): Boolean {
            if (sample.listingId.isNotEmpty() && !seenIds.add(sample.listingId)) return false
            val prior = if (initialized) computeEstimate() else null
            window.addLast(sample)
            val cap = options.windowSize.coerceAtLeast(4)
            while (window.size > cap) {
                val dropped = window.removeFirst()
                if (dropped.listingId.isNotEmpty() && window.none { it.listingId == dropped.listingId }) {
                    seenIds.remove(dropped.listingId)
                }
            }
            updateEwma(sample.unitPrice, prior)
            return true
        }

        fun estimate(): FairValueEstimate? = if (window.isEmpty()) null else computeEstimate()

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
        )

        fun restore(snapshot: FairValueSnapshot) {
            window.clear()
            seenIds.clear()
            val cap = options.windowSize.coerceAtLeast(4)
            for (sample in snapshot.samples.takeLast(cap)) {
                window.addLast(sample)
                if (sample.listingId.isNotEmpty()) seenIds.add(sample.listingId)
            }
            ewma = snapshot.ewma
            initialized = window.isNotEmpty() && ewma > 0.0
            if (!initialized && window.isNotEmpty()) {
                ewma = medianOf(sellerRepresentatives().first)
                initialized = true
            }
        }

        private fun updateEwma(price: Double, prior: FairValueEstimate?) {
            val (reps, distinctSellers) = sellerRepresentatives()
            val med = medianOf(reps)
            if (!initialized || prior == null || !prior.isConfident) {
                ewma = med
                initialized = true
                return
            }
            if (price > prior.fairValue * options.maxSpikeRatio) return
            val clamped = price.coerceIn(prior.bounds.lowerFence, prior.bounds.upperFence)
            val alpha = options.ewmaAlpha.coerceIn(0.05, 0.9)
            ewma = alpha * clamped + (1.0 - alpha) * ewma
            if (distinctSellers < options.minDistinctSellers) ewma = minOf(ewma, med)
        }

        private fun computeEstimate(): FairValueEstimate {
            val (reps, distinctSellers) = sellerRepresentatives()
            val sorted = reps.sorted()
            val med = medianOfSorted(sorted)
            val bounds = computeBounds(sorted, med)
            val currentEwma = if (initialized && ewma > 0.0) ewma else med
            val confident = sorted.size >= options.minSamples && distinctSellers >= options.minDistinctSellers
            return FairValueEstimate(
                item = item,
                median = med,
                ewma = currentEwma,
                bounds = bounds,
                sampleCount = sorted.size,
                distinctSellers = distinctSellers,
                isConfident = confident,
            )
        }

        private fun sellerRepresentatives(): Pair<List<Double>, Int> {
            val hasNamedSellers = window.any { it.seller.isNotBlank() }
            if (!hasNamedSellers) {
                val prices = window.map { it.unitPrice }
                return prices to prices.size
            }
            val bySeller = LinkedHashMap<String, MutableList<Double>>()
            for (sample in window) {
                val key = sample.seller.trim().lowercase(Locale.ROOT).ifEmpty { ANONYMOUS_SELLER }
                bySeller.computeIfAbsent(key) { ArrayList() }.add(sample.unitPrice)
            }
            val reps = bySeller.values.map { list -> medianOf(list) }
            return reps to bySeller.size
        }

        private fun computeBounds(sorted: List<Double>, med: Double): PriceBounds {
            if (sorted.size < 4) {
                val margin = med * MIN_SPREAD_RATIO
                return PriceBounds((med - margin).coerceAtLeast(0.0), med + margin)
            }
            val q1 = percentile(sorted, 0.25)
            val q3 = percentile(sorted, 0.75)
            val iqr = (q3 - q1).coerceAtLeast(0.0)
            val margin = maxOf(iqr * options.iqrMultiplier, med * MIN_SPREAD_RATIO)
            return PriceBounds(
                lowerFence = (q1 - margin).coerceAtLeast(0.0),
                upperFence = q3 + margin,
            )
        }
    }

    private companion object {
        const val ANONYMOUS_SELLER = "_anonymous"
        const val MIN_SPREAD_RATIO = 0.25
        const val BAIT_OVERPAY_RATIO = 1.15
        const val TRAP_SPREAD_RATIO = 2.0

        fun medianOf(values: List<Double>): Double = medianOfSorted(values.sorted())

        fun medianOfSorted(sorted: List<Double>): Double {
            val n = sorted.size
            if (n == 0) return 0.0
            val mid = n / 2
            return if (n and 1 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5
        }

        fun percentile(sorted: List<Double>, p: Double): Double {
            if (sorted.isEmpty()) return 0.0
            val pos = p * (sorted.size - 1)
            val lo = pos.toInt().coerceIn(0, sorted.lastIndex)
            val hi = (lo + 1).coerceIn(0, sorted.lastIndex)
            val frac = pos - lo
            return sorted[lo] + (sorted[hi] - sorted[lo]) * frac
        }
    }
}
