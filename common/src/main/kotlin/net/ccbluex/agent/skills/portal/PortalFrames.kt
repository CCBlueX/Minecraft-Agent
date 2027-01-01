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

/**
 * Finds nether portals, frames to repair and places to cast one.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public object PortalFrames {

    private const val MIN_RUINED_OBSIDIAN = 4

    internal val ORIENTATIONS = listOf(
        Direction.EAST to Direction.SOUTH,
        Direction.EAST to Direction.NORTH,
        Direction.SOUTH to Direction.EAST,
        Direction.SOUTH to Direction.WEST,
    )

    /**
     * Where a portal can be cast within [radius] blocks of [center], the quickest first: a frame that stands in part,
     * then the best place of each [PortalKind].
     *
     * @agent claude-opus-5-6
     */
    @JvmStatic
    @JvmOverloads
    public fun findSites(level: BlockGetter, center: BlockPos, radius: Int = 24): List<PortalSite> {
        val lava = lavaSources(level, center, radius)
        return listOfNotNull(
            findExisting(level, center, radius),
            findPoolSite(level, center, lava),
            findPillarSite(level, center, lava),
            findRockSite(level, center, lava),
            findRavineSite(level, center, radius),
        )
    }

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
}
