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
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter

/**
 * Solid rock for a [RockCast] beside the pool nearest to [center] that has enough [lava], its upper step level with the
 * shore so that every trip for lava is short.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal fun findRockSite(level: BlockGetter, center: BlockPos, lava: List<BlockPos>): PortalSite? {
    val pool = lava.sortedBy { it.distSqr(center) }.firstOrNull { source ->
        lava.count { it.closerThan(source, POOL_SIZE) } >= LAVA_NEEDED
    } ?: return null
    val shore = pool.above()
    return BlockPos.betweenClosed(
        shore.offset(-SEARCH_RANGE, -SEARCH_DEPTH, -SEARCH_RANGE),
        shore.offset(SEARCH_RANGE, SEARCH_DEPTH, SEARCH_RANGE),
    ).map { it.immutable() }.flatMap { origin ->
        PortalFrames.ORIENTATIONS.map { (right, front) -> PortalSite(origin, right, front, PortalKind.ROCK) }
    }.sortedBy { site -> site.topStep.distSqr(shore) + site.topStep.distSqr(center) / 4 }
        .firstOrNull { isSolidRock(level, it) }
}

@OptIn(ExperimentalAgentApi::class)
private val PortalSite.topStep: BlockPos get() = at(1, 3, 2)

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
    private val topStep = site.topStep

    override suspend fun buildMold(): String? {
        if (!walk(topStep, 0.4)) return "could not dig to ${topStep.toShortString()}"
        mold = carvedCells(site) + site.frame + walls(site)
        for (cell in carvedCells(site) + (site.frame - site.bottom.toSet())) {
            if (isCast(cell) || level.getBlockState(cell).isAir || !level.getFluidState(cell).isEmpty) continue
            if (agent.pickaxeTier() == 0) return "no pickaxe left"
            if ((1..2).none { agent.dig(cell, forDrops = false) }) return "could not carve ${cell.toShortString()}"
        }
        return null
    }

    /**
     * Walks on to [pos]; where water and lava met on the steps, it digs out the stone they left.
     */
    private suspend fun step(pos: BlockPos): Boolean = (1..2).any {
        listOf(pos.above(), pos).filter { level.getBlockState(it).isFaceSturdy(level, it, Direction.UP) }
            .forEach { agent.dig(it, forDrops = false) }
        walk(pos, 0.3).also { arrived -> if (!arrived) waitTicks(20) }
    }

    override suspend fun climb(column: Int): Boolean = feet == topStep || step(topStep)

    override suspend fun standLow(): Boolean = climb(1) && step(lowStep)

    override suspend fun leave(towards: BlockPos) {
        if (feet == lowStep) walk(topStep, 0.3)
    }

    override fun drains(column: Int): List<BlockPos> = emptyList()
}

private const val SEARCH_RANGE = 9
private const val SEARCH_DEPTH = 5
private const val LAVA_NEEDED = 12
private const val POOL_SIZE = 7.0

/**
 * The cells to dig, from the steps on down.
 */
@OptIn(ExperimentalAgentApi::class)
private fun carvedCells(site: PortalSite): List<BlockPos> =
    (5 downTo 3).map { site.at(1, it, 2) } + (4 downTo 2).map { site.at(2, it, 2) } +
        (5 downTo 1).flatMap { dy -> listOf(1, 0).flatMap { depth -> (1..2).map { site.at(it, dy, depth) } } }

@OptIn(ExperimentalAgentApi::class)
private fun isSolidRock(level: BlockGetter, site: PortalSite): Boolean {
    val carved = carvedCells(site) + site.frame
    val approach = listOf(site.at(1, 3, 3), site.at(1, 4, 3), site.at(1, 4, 4), site.at(1, 5, 4))
    return isSafeToOpen(level, carved + approach) &&
        (carved + walls(site)).all { level.getBlockState(it).isFaceSturdy(level, it, Direction.UP) }
}

@OptIn(ExperimentalAgentApi::class)
private fun walls(site: PortalSite): List<BlockPos> =
    (0..3).flatMap { column -> (0..5).map { site.at(column, it, -1) } } +
        (1..3).flatMap { listOf(site.at(-1, it), site.at(4, it)) } +
        (1..2).flatMap { listOf(site.at(it, -1), site.at(it, 0, 1), site.at(it, 6)) } +
        (1..2).flatMap { listOf(site.at(0, it, 1), site.at(3, it, 1)) } +
        site.at(2, 1, 2) + site.at(1, 1, 2) + site.at(1, 2, 2)
