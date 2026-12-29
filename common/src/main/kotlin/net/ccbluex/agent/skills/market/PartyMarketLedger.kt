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
 * Thread-safe shared market coordination ledger across a co-op party of SMP bots: shares rolling [FairValueTracker]
 * baselines and fill velocity, broadcasts raced/sold-out listing blacklists, reserves in-flight `/ah` listing ids so
 * teammates never bid against each other, blocks buying or undercutting a teammate's own listings, and aggregates
 * team-wide [MarketExposure] commitments so combined bankroll caps hold across the whole party.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class PartyMarketLedger @JvmOverloads constructor(
    public val fairValue: FairValueTracker = FairValueTracker(),
    public val claimTtlTicks: Long = DEFAULT_CLAIM_TTL_TICKS,
    public val blacklistTtlTicks: Long = DEFAULT_BLACKLIST_TTL_TICKS,
) {

    private data class Claim(
        val member: String,
        val expiresAtTick: Long,
        val item: Item? = null,
        val reservedAmount: Double = 0.0,
    )

    private val members = LinkedHashSet<String>()
    private val claims = LinkedHashMap<String, Claim>()
    private val blacklistedListings = LinkedHashMap<String, Long>()
    private val blacklistedOrders = LinkedHashMap<String, Long>()
    private val memberCommitted = LinkedHashMap<String, Map<Item, Double>>()
    private val memberBalances = LinkedHashMap<String, Double>()

    /**
     * Number of duplicate or self-bidding attempts prevented across the party.
     */
    @Volatile
    public var duplicateBidsPrevented: Int = 0
        private set

    /**
     * Number of raced/unavailable listings blacklisted into the shared ledger.
     */
    @Volatile
    public var sharedBlacklists: Int = 0
        private set

    /**
     * Registered member names currently coordinated by this ledger.
     */
    public val memberNames: Set<String>
        @Synchronized get() = members.toSet()

    /**
     * Registers [memberName] in the party roster so teammates never buy or undercut their `/ah` listings.
     */
    @Synchronized
    public fun registerMember(memberName: String) {
        val clean = memberName.trim()
        if (clean.isNotEmpty()) members += clean
    }

    /**
     * Whether [seller] belongs to a registered party member (case-insensitive).
     */
    @Synchronized
    public fun isPartySeller(seller: String): Boolean {
        val clean = seller.trim()
        if (clean.isEmpty()) return false
        return members.any { it.equals(clean, ignoreCase = true) }
    }

    /**
     * Observes [listings] into the shared [fairValue] tracker at [nowTicks].
     */
    @Synchronized
    @JvmOverloads
    public fun observeAll(listings: Collection<Listing>, nowTicks: Long = 0L): Int =
        fairValue.observeAll(listings, nowTicks)

    /**
     * Records a completed sale or fill for [item] at [nowTicks] in the shared [fairValue] tracker.
     */
    @Synchronized
    @JvmOverloads
    public fun recordFill(item: Item, nowTicks: Long = -1L) {
        fairValue.recordFill(item, nowTicks)
    }

    /**
     * Attempts to reserve [listingId] exclusively for [memberName] until `nowTicks + claimTtlTicks`; returns false if
     * blacklisted or already claimed by another teammate, incrementing [duplicateBidsPrevented]. Optional [item] and
     * [reservedAmount] account for in-flight capital before the purchased item is relisted.
     */
    @Synchronized
    @JvmOverloads
    public fun tryClaimListing(
        listingId: String,
        memberName: String,
        nowTicks: Long,
        item: Item? = null,
        reservedAmount: Double = 0.0,
    ): Boolean {
        prune(nowTicks)
        if (listingId in blacklistedListings) {
            duplicateBidsPrevented++
            return false
        }
        val existing = claims[listingId]
        if (existing != null && !existing.member.equals(memberName, ignoreCase = true)) {
            duplicateBidsPrevented++
            return false
        }
        claims[listingId] = Claim(
            member = memberName,
            expiresAtTick = nowTicks + claimTtlTicks.coerceAtLeast(1L),
            item = item,
            reservedAmount = reservedAmount.coerceAtLeast(0.0),
        )
        return true
    }

    /**
     * Releases an in-flight claim on [listingId] held by [memberName].
     */
    @Synchronized
    public fun releaseListing(listingId: String, memberName: String) {
        val existing = claims[listingId]
        if (existing != null && existing.member.equals(memberName, ignoreCase = true)) {
            claims.remove(listingId)
        }
    }

    /**
     * Marks [listingId] bought and globally unavailable across the party so no other member attempts to buy it.
     */
    @Synchronized
    public fun markListingBought(listingId: String, nowTicks: Long) {
        claims.remove(listingId)
        blacklistedListings[listingId] = nowTicks + blacklistTtlTicks.coerceAtLeast(1L)
    }

    /**
     * Broadcasts a raced or sold-out [listingId] to all party members for [blacklistTtlTicks].
     */
    @Synchronized
    public fun blacklistListing(listingId: String, nowTicks: Long) {
        claims.remove(listingId)
        if (blacklistedListings.put(listingId, nowTicks + blacklistTtlTicks.coerceAtLeast(1L)) == null) {
            sharedBlacklists++
        }
    }

    /**
     * Broadcasts a filled or invalid [orderId] across the party for [blacklistTtlTicks].
     */
    @Synchronized
    public fun blacklistOrder(orderId: String, nowTicks: Long) {
        if (blacklistedOrders.put(orderId, nowTicks + blacklistTtlTicks.coerceAtLeast(1L)) == null) {
            sharedBlacklists++
        }
    }

    /**
     * Whether [listing] is currently blocked for [memberName] because it is blacklisted, owned by a party member, or
     * claimed in-flight by another teammate.
     */
    @Synchronized
    public fun isListingBlockedFor(memberName: String, listing: Listing, nowTicks: Long): Boolean {
        prune(nowTicks)
        if (listing.id in blacklistedListings) return true
        if (listing.source == ListingSource.AUCTION && isPartySeller(listing.seller)) {
            duplicateBidsPrevented++
            return true
        }
        val claim = claims[listing.id]
        if (claim != null && !claim.member.equals(memberName, ignoreCase = true)) {
            duplicateBidsPrevented++
            return true
        }
        return false
    }

    /**
     * Whether [orderId] is currently blacklisted across the party.
     */
    @Synchronized
    public fun isOrderBlocked(orderId: String, nowTicks: Long): Boolean {
        prune(nowTicks)
        return orderId in blacklistedOrders
    }

    /**
     * Publishes [memberName]'s live cash balance, active [AuctionBook] commitments and any [pendingByItem] in-flight
     * sniped inventory cost into the shared exposure view.
     */
    @Synchronized
    @JvmOverloads
    public fun reportMemberState(
        memberName: String,
        cashBalance: Double,
        book: AuctionBook,
        pendingByItem: Map<Item, Double> = emptyMap(),
    ) {
        val key = normalizeMember(memberName)
        if (key.isEmpty()) return
        registerMember(memberName)
        memberBalances[key] = cashBalance.coerceAtLeast(0.0)
        val merged = LinkedHashMap<Item, Double>(MarketExposure.committedByItem(book))
        for ((item, cost) in pendingByItem) {
            if (cost > 0.0) merged.merge(item, cost, Double::plus)
        }
        memberCommitted[key] = merged
    }

    /**
     * Aggregated per-item capital currently committed across every reporting party member and in-flight claims.
     */
    @Synchronized
    public fun teamCommittedByItem(): Map<Item, Double> {
        val total = LinkedHashMap<Item, Double>()
        for (bookMap in memberCommitted.values) {
            for ((item, amount) in bookMap) {
                total.merge(item, amount.coerceAtLeast(0.0), Double::plus)
            }
        }
        for (claim in claims.values) {
            val item = claim.item
            if (item != null && claim.reservedAmount > 0.0) {
                total.merge(item, claim.reservedAmount, Double::plus)
            }
        }
        return total
    }

    /**
     * Combined cash balance reported across all party members.
     */
    @Synchronized
    public fun teamCashBalance(): Double = memberBalances.values.sum()

    /**
     * Combined equity (cash + committed capital) reported across all party members.
     */
    @Synchronized
    public fun teamEquity(): Double = teamCashBalance() + teamCommittedByItem().values.sum()

    /**
     * Maximum additional currency [memberName] may deploy into [item] while respecting both its own cash reserve and
     * team-wide [limits] over combined party equity.
     */
    @Synchronized
    @JvmOverloads
    public fun availableTeamBudgetFor(
        memberName: String,
        item: Item,
        ownCashBalance: Double,
        reserveBalance: Double,
        limits: ExposureLimits = ExposureLimits(),
    ): Double {
        val ownSpendable = (ownCashBalance - reserveBalance).coerceAtLeast(0.0)
        if (ownSpendable <= 0.0) return 0.0
        val key = normalizeMember(memberName)
        if (key.isNotEmpty()) memberBalances[key] = ownCashBalance.coerceAtLeast(0.0)
        val committed = teamCommittedByItem()
        val teamCash = maxOf(teamCashBalance(), ownCashBalance.coerceAtLeast(0.0))
        val teamRoom = MarketExposure.availableBudgetFor(
            item = item,
            cashBalance = teamCash,
            reserveBalance = 0.0,
            committedByItem = committed,
            limits = limits,
        )
        return minOf(ownSpendable, teamRoom).coerceAtLeast(0.0)
    }

    /**
     * Captures a restart-resilient [PartyMarketLedgerSnapshot] of registered members, shared fair-value baselines
     * and party collision counters.
     */
    @Synchronized
    @JvmOverloads
    public fun snapshot(savedAtTicks: Long = 0L): PartyMarketLedgerSnapshot = PartyMarketLedgerSnapshot(
        members = members.toSet(),
        fairValues = fairValue.snapshot(),
        duplicateBidsPrevented = duplicateBidsPrevented,
        sharedBlacklists = sharedBlacklists,
        savedAtTicks = savedAtTicks.coerceAtLeast(0L),
    )

    /**
     * Restores persisted party members, fair-value baselines and counters from [snapshot] across server restarts.
     */
    @Synchronized
    public fun restore(snapshot: PartyMarketLedgerSnapshot) {
        for (member in snapshot.members) registerMember(member)
        if (snapshot.fairValues.isNotEmpty()) fairValue.restore(snapshot.fairValues)
        duplicateBidsPrevented = maxOf(duplicateBidsPrevented, snapshot.duplicateBidsPrevented.coerceAtLeast(0))
        sharedBlacklists = maxOf(sharedBlacklists, snapshot.sharedBlacklists.coerceAtLeast(0))
    }

    private fun prune(nowTicks: Long) {
        if (nowTicks <= 0L) return
        claims.entries.removeIf { it.value.expiresAtTick <= nowTicks }
        blacklistedListings.entries.removeIf { it.value <= nowTicks }
        blacklistedOrders.entries.removeIf { it.value <= nowTicks }
    }

    private fun normalizeMember(name: String): String = name.trim().lowercase(Locale.ROOT)

    public companion object {
        public const val DEFAULT_CLAIM_TTL_TICKS: Long = 80L
        public const val DEFAULT_BLACKLIST_TTL_TICKS: Long = 600L
    }
}
