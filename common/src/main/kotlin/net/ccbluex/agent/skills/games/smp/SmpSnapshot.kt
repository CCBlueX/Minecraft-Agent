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
import net.ccbluex.agent.skills.market.AuctionBookSnapshot
import net.ccbluex.agent.skills.market.FairValueSnapshot

/**
 * Immutable persistence record of base, vault and compromised coordinates across reconnects and dimensions.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StashSnapshot @JvmOverloads constructor(
    public val stash: StashState = StashState(),
    public val serverHome: BlockPos? = null,
    public val landingPos: BlockPos? = null,
    public val baseBuilt: Boolean = false,
    public val compromisedLocations: Set<BlockPos> = emptySet(),
    public val dimensionId: String = stash.dimensionId,
    public val dimensionStashes: Map<String, StashState> = emptyMap(),
) {
    /**
     * Returns the saved [StashState] for [dimension], falling back to [stash] when its [StashState.dimensionId]
     * matches; null when no vault is recorded in [dimension].
     */
    public fun stashFor(dimension: String): StashState? =
        dimensionStashes[dimension] ?: stash.takeIf { it.dimensionId == dimension }
}

/**
 * Immutable persistence record of learned fair-value baselines, live balances and category multipliers.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MarketSnapshot @JvmOverloads constructor(
    public val fairValues: List<FairValueSnapshot> = emptyList(),
    public val liveBalance: Double? = null,
    public val liveSecondaryBalance: Double? = null,
    public val globalMultiplier: Double? = null,
    public val categoryMultipliers: Map<String, Double> = emptyMap(),
    public val stackedMultipliers: Map<String, Double> = emptyMap(),
)

/**
 * Immutable persistence record of co-op party role, trusted roster, shared chest and pending TPA queue.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PartySnapshot @JvmOverloads constructor(
    public val role: Role = Role.GENERAL,
    public val trustedTeammates: Set<String> = emptySet(),
    public val sharedChest: BlockPos? = null,
    public val pendingTpaOffers: List<PendingTpa> = emptyList(),
)

/**
 * Reconnect-resilient immutable snapshot of an [Smp] session: captures concealed base/vault and compromised
 * coordinates, active `/ah` slots and partial multi-trip buy-order progress, learned fair-value baselines, and the
 * co-op party roster so a fresh session resumes mid-run with zero duplicated listings or stranded items.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SmpSnapshot @JvmOverloads constructor(
    public val stash: StashSnapshot = StashSnapshot(),
    public val auctions: AuctionBookSnapshot = AuctionBookSnapshot(),
    public val market: MarketSnapshot = MarketSnapshot(),
    public val party: PartySnapshot = PartySnapshot(),
    public val savedAtTicks: Long = 0L,
    public val version: Int = CURRENT_VERSION,
    public val farmYields: List<FarmYieldReport> = emptyList(),
    public val shulkerCatalog: List<ShulkerEntry> = emptyList(),
) {
    public companion object {
        public const val CURRENT_VERSION: Int = 4
    }
}
