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
import java.util.TreeMap
import java.util.TreeSet

/**
 * What a team of bots on one market shares, so that they never bid for the same listing, buy from each other or put
 * too much of their money into one item. For one thread only.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class PartyMarketLedger @JvmOverloads constructor(
    public val fairValue: FairValueTracker = FairValueTracker(),
    private val claimTicks: Long = 80L,
    private val blockTicks: Long = 600L,
) {
    /**
     * What a ledger keeps over a restart.
     */
    public data class Snapshot @JvmOverloads constructor(
        public val members: Set<String> = emptySet(),
        public val fairValues: Map<String, FairValueTracker.History> = emptyMap(),
    )

    private class Claim(val member: String, val item: Item, val price: Double, val until: Long)

    private class Member(val cash: Double = 0.0, val committed: Map<Item, Double> = emptyMap())

    private val members = TreeMap<String, Member>(String.CASE_INSENSITIVE_ORDER)
    private val claims = HashMap<String, Claim>()
    private val blockedUntil = HashMap<String, Long>()
    private val ticked = TreeSet<String>(String.CASE_INSENSITIVE_ORDER)
    private var clock = 0L

    internal val ticks: Long get() = maxOf(clock, fairValue.now)

    /**
     * Advances the clock the members share once all of them have ticked, whenever each of them joined.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    internal fun tick(member: String) {
        if (ticked.isNotEmpty() && ticked.add(member)) return
        ticked.clear()
        ticked.add(member)
        clock = ticks + 1
    }

    private val collisions = LinkedHashSet<String>()

    /**
     * How many listings a member left to another one.
     */
    public var collisionsPrevented: Int = 0
        private set

    public fun register(member: String) {
        members.putIfAbsent(member, Member())
    }

    public fun isMember(name: String): Boolean = name in members

    public fun report(member: String, cash: Double, committed: Map<Item, Double>) {
        members[member] = Member(cash, committed)
    }

    /**
     * Reserves [listing] for [member] while it buys; false when another member has it or it is gone.
     *
     * @agent gemini-4-neon
     */
    public fun claim(listing: Listing, member: String, nowTicks: Long): Boolean {
        claims.values.removeIf { it.until <= nowTicks }
        if (isBlocked(listing, member, nowTicks)) return false
        claims[listing.id] = Claim(member, listing.stack.item, listing.price, nowTicks + claimTicks)
        return true
    }

    public fun release(listing: Listing) {
        claims.remove(listing.id)
    }

    /**
     * Keeps every member away from a listing or an order for a while.
     */
    public fun block(id: String, nowTicks: Long) {
        claims.remove(id)
        blockedUntil.values.removeIf { it <= nowTicks }
        blockedUntil[id] = nowTicks + blockTicks
    }

    /** @agent gemini-4-neon */
    public fun isBlocked(listing: Listing, member: String, nowTicks: Long): Boolean {
        val claim = claims[listing.id]?.takeIf { it.until > nowTicks }
        val isOthers = isMember(listing.seller) || claim != null && !claim.member.equals(member, ignoreCase = true)
        if (isOthers && collisions.add("$member ${listing.id}")) {
            collisionsPrevented++
            if (collisions.size > 1_024) collisions.removeFirst()
        }
        return isOthers || isBlocked(listing.id, nowTicks)
    }

    public fun isBlocked(id: String, nowTicks: Long): Boolean = (blockedUntil[id] ?: 0L) > nowTicks

    public fun committed(nowTicks: Long): Map<Item, Double> {
        val total = HashMap<Item, Double>()
        members.values.forEach { member ->
            member.committed.forEach { (item, money) -> total.merge(item, money, Double::plus) }
        }
        for (claim in claims.values) if (claim.until > nowTicks) total.merge(claim.item, claim.price, Double::plus)
        return total
    }

    public val cash: Double get() = members.values.sumOf { it.cash }

    public fun snapshot(): Snapshot = Snapshot(members.keys.toSet(), fairValue.snapshot())

    public fun restore(snapshot: Snapshot) {
        snapshot.members.forEach(::register)
        fairValue.restore(snapshot.fairValues)
    }
}
