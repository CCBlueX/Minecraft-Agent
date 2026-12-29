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
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item

/**
 * Class of hostile trap or ambush detected around a Nether or End portal exit.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class PortalHazardKind {
    OBSIDIAN_CAGE,
    LAVA_TRAP,
    COBWEB_TRAP,
    CRYSTAL_AMBUSH,
    PLAYER_AMBUSH,
}

/**
 * Reactive or teleport escape action selected by [PortalSafety] for a trapped portal exit.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class PortalEscapeAction {
    PRE_BUFF_FIRE_RESISTANCE,
    EQUIP_TOTEM,
    WATER_CLEAR,
    CHORUS_ESCAPE,
    BREAK_CAGE,
    EMERGENCY_TELEPORT,
    EVADE_AMBUSH,
    NONE,
}

/**
 * Detected trapped-portal situation around [portalPos] in [dimensionId].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PortalTrap @JvmOverloads constructor(
    public val portalPos: BlockPos,
    public val dimensionId: String,
    public val hazards: Set<PortalHazardKind>,
    public val breakTarget: BlockPos? = null,
    public val camper: Player? = null,
    public val shouldEmergencyTeleport: Boolean = false,
)

/**
 * Dimension-native resource loop target class for Overworld, Nether and End harvesting.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class DimensionResourceKind {
    OVERWORLD_CROPS,
    NETHER_QUARTZ,
    NETHER_GOLD,
    NETHER_BLAZE,
    END_CHORUS,
}

/**
 * Concrete resource node or mob location discovered in [dimensionId] by [PortalSafety.findDimensionResources].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class DimensionResourceTarget(
    public val dimensionId: String,
    public val kind: DimensionResourceKind,
    public val pos: BlockPos,
    public val item: Item,
)

/**
 * Dimension-aware random-teleport command and GUI menu steps produced by [PortalSafety.dimensionRtpPlan].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class DimensionRtpPlan @JvmOverloads constructor(
    public val dimensionId: String,
    public val command: String,
    public val menuSteps: List<MenuButton> = emptyList(),
)

/**
 * Reactive void-edge or void-fall recovery action selected by [PortalSafety.voidRecoveryStep].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class VoidRecoveryAction {
    NONE,
    EDGE_HOLD,
    ELYTRA_ROCKET_CLIMB,
    PEARL_BACK,
    CHORUS_BLINK,
    CLUTCH_BLOCK,
}

/**
 * Multi-dimension portal-escape, resource-loop, pre-portal stash, void-rescue and cross-item arbitrage counters
 * recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class DimensionMetrics @JvmOverloads constructor(
    public val portalTrapsEscaped: Int = 0,
    public val portalTeleportsExecuted: Int = 0,
    public val dimensionResourcesGathered: Int = 0,
    public val chainArbitragesExecuted: Int = 0,
    public val prePortalStashes: Int = 0,
    public val voidRescuesCompleted: Int = 0,
)
