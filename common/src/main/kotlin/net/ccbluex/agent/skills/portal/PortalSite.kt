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

package net.ccbluex.agent.skills.portal

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks

/**
 * How the frame at a [PortalSite] is cast.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public enum class PortalKind {

    /**
     * At the edge of a lava pool, whose lava becomes the bottom of the frame.
     */
    LAVA_POOL,

    /**
     * Under water over a magma ravine: the sea cools the lava, so it needs no water bucket.
     */
    RAVINE,

    /**
     * In solid rock near lava, as beside a cave: the rock around the frame it carves out is the mold.
     */
    ROCK,

    /**
     * On any dry ground with lava around, or a frame that stands in part: water falls through it from a stair.
     */
    PILLAR,
}

/**
 * Where a nether portal stands or goes: a frame four wide and five high without its corners, [origin] at the lower
 * left one, seen from the side [front] faces with [right] to the right.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class PortalSite @JvmOverloads constructor(
    public val origin: BlockPos,
    public val right: Direction,
    public val front: Direction,
    public val kind: PortalKind = PortalKind.PILLAR,
) {

    /**
     * Cell at [column] (0..3 along [right]), [dy] (0..4 up) and [depth] (+ along [front], - behind).
     */
    public fun at(column: Int, dy: Int, depth: Int = 0): BlockPos =
        origin.relative(right, column).above(dy).relative(front, depth)

    public val bottom: List<BlockPos>
        get() = listOf(at(1, 0), at(2, 0))

    public val leftPillar: List<BlockPos>
        get() = listOf(at(0, 1), at(0, 2), at(0, 3))

    public val rightPillar: List<BlockPos>
        get() = listOf(at(3, 1), at(3, 2), at(3, 3))

    public val topBar: List<BlockPos>
        get() = listOf(at(1, 4), at(2, 4))

    /**
     * The ten required obsidian frame positions (corners omitted).
     */
    public val frame: List<BlockPos>
        get() = bottom + leftPillar + rightPillar + topBar

    /**
     * The six interior cells that hold nether portal blocks once lit.
     */
    public val interior: List<BlockPos>
        get() = listOf(at(1, 1), at(2, 1), at(1, 2), at(2, 2), at(1, 3), at(2, 3))

    /**
     * The front working position where the player stands while casting lower blocks and lighting.
     */
    public val standPos: BlockPos
        get() = at(1, 1, 1)

    /**
     * Frame cells that are not obsidian yet in [level].
     */
    public fun missingFrame(level: BlockGetter): List<BlockPos> =
        frame.filter { !level.getBlockState(it).`is`(Blocks.OBSIDIAN) }

    /**
     * Whether all ten required frame blocks are obsidian in [level].
     */
    public fun isFrameComplete(level: BlockGetter): Boolean =
        frame.all { level.getBlockState(it).`is`(Blocks.OBSIDIAN) }

    /**
     * Whether the portal interior contains an active nether portal block in [level].
     */
    public fun isLit(level: BlockGetter): Boolean =
        interior.any { level.getBlockState(it).`is`(Blocks.NETHER_PORTAL) }
}

/**
 * Outcome of building or lighting a nether portal.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface PortalResult {

    /**
     * The portal frame is complete and lit.
     */
    public data class Lit(public val site: PortalSite) : PortalResult

    /**
     * All ten obsidian frame blocks are in place, not yet lit.
     */
    public data class Built(public val site: PortalSite) : PortalResult

    /**
     * The portal could not be built or lit; [reason] explains why.
     */
    public data class Failed(public val reason: String) : PortalResult
}
