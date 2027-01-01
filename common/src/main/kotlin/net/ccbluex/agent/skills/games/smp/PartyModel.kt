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
import net.ccbluex.agent.math.BlockPos

/**
 * Multi-bot co-op SMP team role controlling task specialization around a shared vault and economy.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class Role {
    GENERAL,
    FARMER,
    TRADER,
    WATCHER,
}

/**
 * Minimum consumable stock levels a [Role.TRADER] maintains inside the team's shared chest.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SharedConsumableTargets @JvmOverloads constructor(
    public val minTotems: Int = 2,
    public val minEnderPearls: Int = 4,
    public val minFuel: Int = 16,
)

/**
 * Team role, trusted-member allowlist, shared-chest location, TPA expiry and watcher patrol settings for [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PartyOptions @JvmOverloads constructor(
    public val role: Role = Role.GENERAL,
    public val trustedTeammates: Set<String> = emptySet(),
    public val sharedChest: BlockPos? = null,
    public val tpaExpiryTicks: Long = 600L,
    public val patrolRadius: Double = 10.0,
    public val raidCalloutCooldownTicks: Long = 100L,
    public val sharedConsumables: SharedConsumableTargets = SharedConsumableTargets(),
) {
    internal fun isTrusted(name: String): Boolean = trustedTeammates.any { it.equals(name, ignoreCase = true) }
}

/**
 * Security decision produced by [Party.evaluateTpaOffer] for an incoming [ServerEvent.TpaOffer].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class TpaVerdict {
    ACCEPT,
    DENY_UNTRUSTED,
    DENY_COMBAT_TAGGED,
    DENY_UNBANKED_LOOT,
    DENY_MODE_DISALLOWS_HERE,
    EXPIRED,
}

/**
 * Queued incoming teleport offer tagged with the tick [receivedAtTick] when it arrived.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PendingTpa(
    public val offer: ServerEvent.TpaOffer,
    public val receivedAtTick: Long,
)
