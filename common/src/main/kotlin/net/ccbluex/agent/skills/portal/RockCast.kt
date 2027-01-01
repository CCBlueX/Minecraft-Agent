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
import net.ccbluex.agent.skills.gather.isSafeToOpen
import net.ccbluex.agent.world.BlockGetter

/**
 * The nearest solid rock around [center] for a [RockCast], with enough of [lava] around and its steps towards [center].
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal fun findRockSite(level: BlockGetter, center: BlockPos, lava: List<BlockPos>): PortalSite? {
    if (lava.size < LAVA_NEEDED) return null
    return (-SEARCH_RANGE..SEARCH_RANGE).flatMap { dx ->
        (-SEARCH_RANGE..SEARCH_RANGE).map { dz -> center.offset(dx, -3, dz) }
    }.sortedBy { it.distSqr(center) }.firstNotNullOfOrNull { origin ->
        PortalFrames.ORIENTATIONS.map { (right, front) -> PortalSite(origin, right, front, PortalKind.ROCK) }
            .firstOrNull { isInFront(it, center) && isSolidRock(level, it) }
    }
}

/**
 * Casts underground: carves the frame, its opening and a pit with two steps in front of it out of the rock, which
 * holds the lava in place, and lets the water fall through one half and then the other. It works from the steps and
 * comes and goes over the upper one, where the water does not get.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal class RockCast(agent: Agent, site: PortalSite, lavaRadius: Int) : PillarCast(agent, site, lavaRadius) {

    private val lowStep = site.at(2, 2, 2)
    private val topStep = site.at(1, 3, 2)

    override suspend fun buildMold(): String? {
        if (!walk(topStep, 0.4)) return "could not dig to ${topStep.toShortString()}"
        mold = carvedCells(site) + site.frame + walls(site)
        for (cell in carvedCells(site) + (site.frame - site.bottom.toSet())) {
            if (isCast(cell) || level.getBlockState(cell).isAir || !level.getFluidState(cell).isEmpty) continue
            if (!agent.dig(cell, forDrops = false)) return "could not carve ${cell.toShortString()}"
        }
        return null
    }

    override suspend fun climb(column: Int): Boolean = feet == topStep || walk(topStep, 0.3)

    override suspend fun standLow(): Boolean = climb(1) && walk(lowStep, 0.3)

    override suspend fun leave(towards: BlockPos) {
        if (feet == lowStep) walk(topStep, 0.3)
    }

    override fun drain(column: Int): BlockPos? = null
}

private const val SEARCH_RANGE = 5
private const val LAVA_NEEDED = 10

/**
 * The cells to dig, from the steps on down.
 */
@OptIn(ExperimentalAgentApi::class)
private fun carvedCells(site: PortalSite): List<BlockPos> =
    (5 downTo 3).map { site.at(1, it, 2) } + (4 downTo 2).map { site.at(2, it, 2) } +
        (5 downTo 1).flatMap { dy -> listOf(1, 0).flatMap { depth -> (1..2).map { site.at(it, dy, depth) } } }

@OptIn(ExperimentalAgentApi::class)
private fun isInFront(site: PortalSite, center: BlockPos): Boolean {
    val step = site.at(1, 3, 2)
    val steps = (center.x - step.x) * site.front.stepX + (center.z - step.z) * site.front.stepZ
    return steps > 0 || steps == 0 && center != step && center != site.at(2, 3, 2)
}

@OptIn(ExperimentalAgentApi::class)
private fun isSolidRock(level: BlockGetter, site: PortalSite): Boolean {
    val carved = carvedCells(site) + site.frame
    return isSafeToOpen(level, carved) &&
        (carved + walls(site)).all { level.getBlockState(it).isFaceSturdy(level, it, Direction.UP) }
}

@OptIn(ExperimentalAgentApi::class)
private fun walls(site: PortalSite): List<BlockPos> =
    (0..3).flatMap { column -> (0..5).map { site.at(column, it, -1) } } +
        (1..3).flatMap { listOf(site.at(-1, it), site.at(4, it)) } +
        (1..2).flatMap { listOf(site.at(it, -1), site.at(it, 0, 1), site.at(it, 6)) } +
        (1..2).flatMap { listOf(site.at(0, it, 1), site.at(3, it, 1)) } +
        site.at(2, 1, 2) + site.at(1, 1, 2) + site.at(1, 2, 2)
