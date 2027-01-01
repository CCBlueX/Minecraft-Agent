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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.recoverWaterInPlace
import net.ccbluex.agent.skills.gather.slotOfItem
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Items

/**
 * The best dry ground beside [lava], the sources around [center], for a [PillarCast].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal fun findPillarSite(level: BlockGetter, center: BlockPos, lava: List<BlockPos>): PortalSite? {
    if (lava.size < FRAME_BLOCKS) return null
    return lava.take(24).flatMap { source ->
        (-3..3).flatMap { dx -> (-3..3).map { dz -> source.offset(dx, 0, dz) } }
    }.distinct().flatMap { origin ->
        PortalFrames.ORIENTATIONS.map { (right, front) -> PortalSite(origin, right, front) }
    }.mapNotNull { site -> scorePillar(level, site, center, lava)?.let { site to it } }
        .minByOrNull { it.second }?.first
}

/**
 * Casts on any dry ground: a stair in front of the frame, and water that falls through one half of it and then the
 * other from behind the top, into holes that keep it from running to the lava.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal open class PillarCast(
    agent: Agent,
    site: PortalSite,
    lavaRadius: Int,
) : PortalCast(agent, site, lavaRadius) {

    private val stair = PillarStair(site)

    override suspend fun cast(): String? = agent.validateWaterBucket()
        ?: buildMold()
        ?: castHalf(1)
        ?: castHalf(2)

    protected open suspend fun buildMold(): String? {
        mold = stair.blocks + site.frame + drains(1) + drains(2)
        val (low, front) = stair.low.partition { it !in stair.front }
        return checkSupplies(stair.blocks.count { level.getBlockState(it).canBeReplaced() })
            ?: build(low, site.at(2, 1, 1))
            ?: walked(site.at(2, 1, 2))
            ?: build(front, site.at(2, 1, 1))
            ?: walked(stair.first)
            ?: walked(stair.second)
            ?: walked(stair.step)
            ?: build(stair.sides, site.at(2, 1, 2))
            ?: walked(stair.second)
            ?: build(listOf(stair.step), stair.second)
            ?: climbed(1)
            ?: build(stair.high, site.at(2, 1, 2))
            ?: climbed(2)
            ?: build(stair.end, stair.top)
    }

    private suspend fun climbed(column: Int): String? = if (climb(column)) null else "could not get to the top"

    /**
     * Gets to where the top of the frame's half at [column] is in reach.
     */
    protected open suspend fun climb(column: Int): Boolean {
        if (feet != stair.top) {
            walk(stair.first, 0.6)
            walk(stair.second, 0.6)
            if (!walk(stair.top, 0.6)) return false
        }
        return column == 1 || walk(stair.top.relative(site.right), 0.5)
    }

    /**
     * Gets to where the lower blocks of the frame are in reach.
     */
    protected open suspend fun standLow(): Boolean = walk(stair.beside, 0.4)

    /**
     * Holes the water of the half at [column] falls into, as it runs on over level ground.
     */
    protected open fun drains(column: Int): List<BlockPos> = listOf(site.at(column, 0, -1), site.at(column, 0, 1))

    private suspend fun castHalf(column: Int): String? {
        val outer = if (column == 1) 0 else 3
        val cells = (listOf(site.at(column, 0)) + (1..3).map { site.at(outer, it) } + site.at(column, 4))
            .filterNot(::isCast)
        if (cells.isEmpty()) return null
        for (cell in drains(column) + site.at(column, 0)) {
            if (isCast(cell) || level.getBlockState(cell).isAir) continue
            val isOpen = (1..2).any {
                standLow()
                agent.dig(cell, forDrops = false)
            }
            if (!isOpen) return "could not dig ${cell.toShortString()}"
        }
        val water = site.at(column, 5)
        (climbed(column) ?: pourWater(water, site.at(column, 5, -1), site.front))?.let { return it }
        tickConditional(30) { level.getFluidState(site.at(column, 1)).type == Fluid.WATER }
        val error = cells.firstNotNullOfOrNull { castCell(it) }
        repeat(3) {
            val isBack = agent.slotOfItem(Items.WATER_BUCKET) != null
            if (isBack || level.getFluidState(water).type != Fluid.WATER) return@repeat
            climb(column)
            agent.recoverWaterInPlace(water)
        }
        return error
    }

    private suspend fun castCell(cell: BlockPos): String? {
        val column = if (cell == site.at(2, 4)) 2 else 1
        val isHigh = cell.y >= site.origin.y + 3
        val error = (if (cell == site.at(1, 4)) buildCorner() else null)
            ?: (if (fetchLava(cell)) null else "no lava for ${cell.toShortString()}")
            ?: (if (isHigh) climbed(column) else if (standLow()) null else "could not get in front of the frame")
        return error ?: pourLava(cell, sides) {}
    }

    private suspend fun buildCorner(): String? = climbed(1) ?: build(listOf(site.at(0, 4)), site.at(2, 1, 2))

    private val sides = listOf(
        site.front.opposite, Direction.DOWN, site.right.opposite, site.right, site.front, Direction.UP,
    )

    override suspend fun leave(towards: BlockPos) {
        if (feet.y > site.origin.y + 1) walk(stair.beside, 1.0)
    }
}

/**
 * The blocks a [PillarCast] builds around [site]: the wall behind the frame and the stair in front of it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
private class PillarStair(site: PortalSite) {
    val first = site.at(2, 2, 3)
    val second = site.at(1, 3, 3)
    val top = site.at(1, 4, 2)
    val front = setOf(site.at(1, 2, 3), site.at(1, 2, 2))
    val low = listOf(
        site.at(0, 1, -1), site.at(0, 2, -1), site.at(3, 1, -1), site.at(3, 2, -1),
        site.at(2, 1, 3), site.at(1, 1, 3), site.at(1, 1, 2),
    ) + front
    val step: BlockPos = site.at(1, 3, 2)
    val sides = listOf(site.at(0, 3, -1), site.at(3, 3, -1))
    val high = listOf(site.at(0, 4, -1), site.at(0, 5, -1), site.at(1, 5, -1), site.at(0, 5), site.at(2, 3, 2))
    val end = listOf(site.at(2, 5, -1), site.at(3, 4, -1), site.at(3, 5, -1), site.at(3, 5))
    val beside = site.at(3, 1, 1)

    val blocks = low + step + sides + high + end

    val open = blocks + listOf(site.at(1, 5), site.at(2, 5)) +
        listOf(first, second, top, top.relative(site.right)).flatMap { listOf(it, it.above()) } +
        (0..3).flatMap { column -> (1..4).map { site.at(column, it) } + (1..2).map { site.at(column, it, 1) } }

    val floor = (0..3).map { site.at(it, 0, 1) } + listOf(
        site.at(1, 0, 2), site.at(2, 0, 2), site.at(3, 0, 2), site.at(1, 0, 3), site.at(2, 0, 3),
        site.at(0, 0, -1), site.at(3, 0, -1), site.at(1, 0, -2), site.at(2, 0, -2),
        site.at(1, -1), site.at(2, -1), site.at(1, -1, 1), site.at(2, -1, 1),
    )
}

private const val FRAME_BLOCKS = 10

@OptIn(ExperimentalAgentApi::class)
private fun scorePillar(level: BlockGetter, site: PortalSite, center: BlockPos, lava: List<BlockPos>): Double? {
    val stair = PillarStair(site)
    val isBuildable = stair.open.all { isClearPortalCell(level, it) } &&
        stair.floor.all { isDrySturdyFloor(level, it) } &&
        (site.bottom + site.at(1, 0, -1) + site.at(2, 0, -1)).all { isDiggable(level, it) }
    if (!isBuildable) return null
    val distances = lava.filter { it !in site.frame }.map { it.distSqr(site.standPos) }.filter { it <= 256.0 }
    if (distances.size < FRAME_BLOCKS) return null
    return site.standPos.distSqr(center) * 0.25 + distances.min()
}

private fun isDiggable(level: BlockGetter, pos: BlockPos): Boolean {
    val state = level.getBlockState(pos)
    return state.isAir || state.fluidState.isEmpty && state.getDestroySpeed(level, pos) in 0f..5f
}
