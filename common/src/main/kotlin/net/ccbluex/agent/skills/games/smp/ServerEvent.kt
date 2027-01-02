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
 * What the server, or for the last two a trusted teammate, told the bot.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public sealed interface ServerEvent {
    public data class BalanceUpdated(public val balance: Double) : ServerEvent

    public data class SecondaryCurrencyUpdated(public val balance: Double) : ServerEvent

    /**
     * Sell prices of [category] changed; a boost multiplies on top of that.
     */
    public data class MultiplierUpdated @JvmOverloads constructor(
        public val category: String,
        public val multiplier: Double,
        public val isBoost: Boolean = false,
    ) : ServerEvent

    public data class CombatTagUpdated(public val remainingTicks: Int) : ServerEvent

    public data class HeartsUpdated(public val hearts: Int) : ServerEvent

    public data class CommandRejected(public val reason: String) : ServerEvent

    public data class TeleportCancelled(public val reason: String) : ServerEvent

    /**
     * The listing or order the bot is at is gone.
     */
    public data class ListingUnavailable(public val detail: String) : ServerEvent

    public data class SaleCompleted(public val amount: Double) : ServerEvent

    public data class AuctionSold(public val amount: Double) : ServerEvent

    public data class AuctionExpired(public val detail: String) : ServerEvent

    public data class PostedOrderFilled @JvmOverloads constructor(
        public val detail: String,
        public val quantity: Int = 0,
    ) : ServerEvent

    public data class TpaOffer(public val sender: String, public val isHere: Boolean) : ServerEvent

    public data class TeamAlert(public val message: String, public val sender: String) : ServerEvent

    public data class CallForHelp(public val message: String, public val sender: String) : ServerEvent

    public companion object {
        /**
         * The category of a multiplier for everything the server buys.
         */
        public const val ALL_CATEGORIES: String = "all"
    }
}
