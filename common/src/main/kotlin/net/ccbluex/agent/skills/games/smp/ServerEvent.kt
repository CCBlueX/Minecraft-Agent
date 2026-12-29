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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.ExperimentalAgentApi

/**
 * Typed live state event parsed from a server's scoreboard sidebar, actionbar or chat stream.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface ServerEvent {

    /**
     * Primary currency balance reported as [balance].
     *
     * @agent gemini-4-neon
     */
    public data class BalanceUpdated(public val balance: Double) : ServerEvent

    /**
     * Secondary currency (shards, tokens or gems) balance reported as [balance].
     *
     * @agent gemini-4-neon
     */
    public data class SecondaryCurrencyUpdated(public val balance: Double) : ServerEvent

    /**
     * Category sell multiplier updated to [multiplier] for [category] (`"all"` when server-wide).
     *
     * @agent gemini-4-neon
     */
    public data class MultiplierUpdated(
        public val category: String,
        public val multiplier: Double,
    ) : ServerEvent

    /**
     * Remaining PvP combat-tag duration updated to [remainingTicks] ticks (`0` when combat tag cleared).
     *
     * @agent gemini-4-neon
     */
    public data class CombatTagUpdated(public val remainingTicks: Int) : ServerEvent

    /**
     * A dispatched command was rejected by the server with message [reason].
     *
     * @agent gemini-4-neon
     */
    public data class CommandRejected(public val reason: String) : ServerEvent

    /**
     * An attempted auction listing or buy order is already sold, filled or expired ([detail]).
     *
     * @agent gemini-4-neon
     */
    public data class ListingUnavailable(public val detail: String) : ServerEvent

    /**
     * A market sale or order delivery completed for [amount] through [channel].
     *
     * @agent gemini-4-neon
     */
    public data class SaleCompleted(
        public val amount: Double,
        public val channel: String,
    ) : ServerEvent

    /**
     * An in-flight teleport warmup was cancelled by the server ([reason]).
     *
     * @agent gemini-4-neon
     */
    public data class TeleportCancelled(public val reason: String) : ServerEvent

    /**
     * Heart-stealing server heart count reported as [hearts].
     *
     * @agent gemini-4-neon
     */
    public data class HeartsUpdated(public val hearts: Int) : ServerEvent

    /**
     * Incoming player teleport request from [sender]; [isHere] is true when requesting to pull the agent to them.
     *
     * @agent gemini-4-neon
     */
    public data class TpaOffer(
        public val sender: String,
        public val isHere: Boolean,
    ) : ServerEvent

    /**
     * One of the agent's own auction listings expired and awaits reclaim ([detail]).
     *
     * @agent gemini-4-neon
     */
    public data class AuctionExpired(public val detail: String) : ServerEvent

    /**
     * Team warning or raid alert received via team chat ([message], optional [sender]).
     *
     * @agent gemini-4-neon
     */
    public data class TeamAlert @JvmOverloads constructor(
        public val message: String,
        public val sender: String = "",
    ) : ServerEvent

    /**
     * One of the agent's own posted buy orders filled and awaits claiming from the order menu ([detail]).
     *
     * @agent gemini-4-neon
     */
    public data class PostedOrderFilled @JvmOverloads constructor(
        public val detail: String,
        public val quantity: Int = 0,
    ) : ServerEvent
}
