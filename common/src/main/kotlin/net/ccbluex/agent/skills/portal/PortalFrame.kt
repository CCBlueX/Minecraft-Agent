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
import net.ccbluex.agent.skills.gather.isExposed
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid

/**
 * The geometry of a 4 by 5 nether portal at [origin] (bottom-left outer corner), spanning columns 0..3 along [right]
 * with the working side facing [front]. The ten required obsidian blocks omit the four optional corners; the casting
 * mold stands behind the frame (depth -1 and -2) so none of it blocks the 2 by 3 portal interior.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PortalSite(
    public val origin: BlockPos,
    public val right: Direction,
    public val front: Direction,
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

    internal val leftDrain: BlockPos get() = at(1, 0, -1)
    internal val rightDrain: BlockPos get() = at(2, 0, -1)
    internal val leftWater: BlockPos get() = at(1, 5, 0)
    internal val rightWater: BlockPos get() = at(2, 5, 0)
    internal val leftWaterWall: BlockPos get() = at(1, 5, -1)
    internal val rightWaterWall: BlockPos get() = at(2, 5, -1)
    internal val topLeftCorner: BlockPos get() = at(0, 4, 0)
    internal val step1Pos: BlockPos get() = at(2, 2, 3)
    internal val step2Pos: BlockPos get() = at(1, 3, 3)
    internal val highStandPos: BlockPos get() = at(1, 4, 2)
    internal val highStandRightPos: BlockPos get() = at(2, 4, 2)

    /**
     * Ground-reachable mold blocks: backing pillars up to y = 2 plus the base of the three-step stair.
     */
    internal val lowerMold: List<BlockPos>
        get() = listOf(
            at(0, 1, -1), at(0, 2, -1),
            at(3, 1, -1), at(3, 2, -1),
            at(2, 1, 3), at(1, 1, 3), at(1, 2, 3),
            at(1, 1, 2), at(1, 2, 2),
        )

    /**
     * Mid-height backing blocks at y = 3 placed from [topStepBlock] (`feet y = 3`, `eyes y = 4.62`) before raising
     * the top stair step.
     */
    internal val midMold: List<BlockPos>
        get() = listOf(at(0, 3, -1), at(3, 3, -1))

    /**
     * Third stair block placed from [step2Pos] so the player can climb to [highStandPos] (eyes at y = 5.62).
     */
    internal val topStepBlock: BlockPos
        get() = at(1, 3, 2)

    /**
     * Upper mold blocks at y = 4..5 placed from [highStandPos] without ever walking behind the frame, plus the
     * adjacent platform block under [highStandRightPos] so top-right casting sees the east face of `at(1, 4, 0)`.
     */
    internal val upperMold: List<BlockPos>
        get() = listOf(
            at(0, 4, -1), at(0, 5, -1),
            leftWaterWall, rightWaterWall,
            at(2, 3, 2),
        )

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

/**
 * Finds existing nether portals, partial ruined portals to repair, and flat sites beside lava pools for fast
 * single-bucket obsidian casting.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object PortalFrames {

    private const val MIN_RUINED_OBSIDIAN = 4
    private const val MIN_LAVA_SOURCES = 10
    private val ORIENTATIONS = listOf(
        Direction.EAST to Direction.SOUTH,
        Direction.EAST to Direction.NORTH,
        Direction.SOUTH to Direction.EAST,
        Direction.SOUTH to Direction.WEST,
    )

    /**
     * The nearest active nether portal block within [radius] horizontally and [depth] vertically of [center].
     */
    @JvmStatic
    @JvmOverloads
    public fun findLitPortal(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 24,
        depth: Int = 8,
    ): BlockPos? {
        val portals = level.nearestBlocks(center, radius, depth, 12) { _, s -> s.`is`(Blocks.NETHER_PORTAL) }
        val bottom = portals.firstOrNull { !level.getBlockState(it.below()).`is`(Blocks.NETHER_PORTAL) }
        return bottom ?: portals.firstOrNull()
    }

    /**
     * Finds a complete or partial 4 by 5 obsidian frame (such as a ruined portal) with at least four obsidian blocks
     * in valid frame positions and no crying obsidian blocking a required frame slot; prefers the most complete frame.
     */
    @JvmStatic
    @JvmOverloads
    public fun findExisting(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 24,
        depth: Int = 8,
    ): PortalSite? {
        val obsidian = level.nearestBlocks(center, radius, depth, 64) { _, state ->
            state.`is`(Blocks.OBSIDIAN)
        }
        if (obsidian.size < MIN_RUINED_OBSIDIAN) return null
        val seen = HashSet<PortalSite>()
        var best: PortalSite? = null
        var bestScore = -1
        for (block in obsidian) {
            for ((right, front) in ORIENTATIONS) {
                for (candidate in sitesContaining(block, right, front)) {
                    if (!seen.add(candidate)) continue
                    val count = existingFrameScore(level, candidate)
                    if (count > bestScore) {
                        bestScore = count
                        best = candidate
                    }
                }
            }
        }
        return best
    }

    /**
     * Finds a dry flat site beside a lava pool within [radius] of [center] where a single-bucket water-curtain cast
     * can form all ten obsidian blocks without flooding the pool.
     */
    @JvmStatic
    @JvmOverloads
    public fun findLavaPoolSite(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 24,
        depth: Int = 8,
    ): PortalSite? {
        val lava = lavaSources(level, center, radius, depth)
        if (lava.size < MIN_LAVA_SOURCES) return null
        var best: PortalSite? = null
        var bestScore = Double.MAX_VALUE
        val checked = HashSet<PortalSite>()
        for (source in lava.take(24)) {
            val candidate = bestSiteAround(level, source, center, lava, checked) ?: continue
            if (candidate.second < bestScore) {
                bestScore = candidate.second
                best = candidate.first
            }
        }
        return best
    }

    private fun bestSiteAround(
        level: BlockGetter,
        source: BlockPos,
        center: BlockPos,
        lava: List<BlockPos>,
        checked: MutableSet<PortalSite>,
    ): Pair<PortalSite, Double>? {
        var best: Pair<PortalSite, Double>? = null
        for (dx in -3..3) {
            for (dz in -3..3) {
                val candidate = bestOrientationAt(
                    level = level,
                    origin = BlockPos(source.x + dx, source.y, source.z + dz),
                    center = center,
                    lava = lava,
                    checked = checked,
                ) ?: continue
                if (best == null || candidate.second < best.second) best = candidate
            }
        }
        return best
    }

    private fun bestOrientationAt(
        level: BlockGetter,
        origin: BlockPos,
        center: BlockPos,
        lava: List<BlockPos>,
        checked: MutableSet<PortalSite>,
    ): Pair<PortalSite, Double>? {
        var best: Pair<PortalSite, Double>? = null
        for ((right, front) in ORIENTATIONS) {
            val site = PortalSite(origin, right, front)
            if (!checked.add(site)) continue
            val score = scoreLavaSite(level, site, center, lava) ?: continue
            if (best == null || score < best.second) best = site to score
        }
        return best
    }

    /**
     * Exposed lava source blocks within [radius] horizontally and [depth] vertically of [center].
     */
    @JvmStatic
    @JvmOverloads
    public fun lavaSources(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 24,
        depth: Int = 8,
    ): List<BlockPos> = level.nearestBlocks(center, radius, depth, 64) { pos, state ->
        state.`is`(Blocks.LAVA) && level.getFluidState(pos).isSource && level.isExposed(pos)
    }

    private fun sitesContaining(pos: BlockPos, right: Direction, front: Direction): List<PortalSite> = listOf(
        PortalSite(pos.relative(right.opposite, 1), right, front),
        PortalSite(pos.relative(right.opposite, 2), right, front),
        PortalSite(pos.below(1), right, front),
        PortalSite(pos.relative(right.opposite, 3).below(1), right, front),
    )

    private fun existingFrameScore(level: BlockGetter, site: PortalSite): Int {
        if (site.frame.any { level.getBlockState(it).`is`(Blocks.CRYING_OBSIDIAN) }) return -1
        val count = site.frame.count { level.getBlockState(it).`is`(Blocks.OBSIDIAN) }
        if (count < MIN_RUINED_OBSIDIAN) return -1
        val blocked = site.interior.any {
            val state = level.getBlockState(it)
            val speed = state.getDestroySpeed(level, it)
            !state.isAir && !state.`is`(Blocks.NETHER_PORTAL) && (speed < 0f || speed >= 20f)
        }
        return if (blocked) -1 else count
    }

    private fun scoreLavaSite(
        level: BlockGetter,
        site: PortalSite,
        center: BlockPos,
        lava: List<BlockPos>,
    ): Double? {
        if (!hasClearAirspace(level, site) || !hasDryFloor(level, site)) return null
        val reserved = site.frame.toSet()
        val missing = site.missingFrame(level).size
        val usableLava = lava.count { it !in reserved && it.distSqr(site.standPos) <= 256.0 }
        if (usableLava < missing) return null
        val nearestLava = lava.filter { it !in reserved }.minOfOrNull { it.distSqr(site.standPos) } ?: return null
        return site.standPos.distSqr(center) * 0.25 + nearestLava + missing * 4.0
    }

    private fun hasClearAirspace(level: BlockGetter, site: PortalSite): Boolean {
        for (column in 0..3) {
            for (dy in 1..4) {
                if (!isOpenForBuild(level, site.at(column, dy, 0))) return false
            }
            for (dy in 1..2) {
                if (!isOpenForBuild(level, site.at(column, dy, 1))) return false
            }
        }
        val moldOpen = site.lowerMold + site.midMold + site.upperMold + listOf(
            site.topStepBlock,
            site.leftWater,
            site.rightWater,
            site.step1Pos,
            site.step1Pos.above(),
            site.step2Pos,
            site.step2Pos.above(),
            site.highStandPos,
            site.highStandPos.above(),
            site.highStandRightPos,
            site.highStandRightPos.above(),
        )
        return moldOpen.all { isOpenForBuild(level, it) }
    }

    private fun hasDryFloor(level: BlockGetter, site: PortalSite): Boolean {
        val frontFloor = (0..3).map { site.at(it, 0, 1) } +
            listOf(site.at(1, 0, 2), site.at(1, 0, 3), site.at(2, 0, 3))
        val backBases = listOf(site.at(0, 0, -1), site.at(3, 0, -1))
        val underBottom = listOf(site.at(1, -1, 0), site.at(2, -1, 0))
        if ((frontFloor + backBases + underBottom).any { !isSturdyDry(level, it) }) return false
        val diggable = listOf(site.at(1, 0, 0), site.at(2, 0, 0), site.leftDrain, site.rightDrain)
        return diggable.all { pos ->
            val state = level.getBlockState(pos)
            state.`is`(Blocks.OBSIDIAN) || state.isAir ||
                (state.fluidState.type == Fluid.EMPTY && state.getDestroySpeed(level, pos) in 0f..5f)
        }
    }

    private fun isOpenForBuild(level: BlockGetter, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return (state.isAir || state.canBeReplaced()) && state.fluidState.isEmpty
    }

    private fun isSturdyDry(level: BlockGetter, pos: BlockPos): Boolean =
        level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP) && level.getFluidState(pos).isEmpty
}
