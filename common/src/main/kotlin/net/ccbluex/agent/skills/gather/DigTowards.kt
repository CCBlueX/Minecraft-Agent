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
package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.Heightmap
import java.util.function.Predicate
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Digs its own way to [target] from [digStart], down first and then along, aside where a cave, a fluid or loose ground
 * is in the way, until [isThere] takes where it stands. Closed in by a cave without monsters it crosses
 * it to where it can dig on, else it climbs back and goes round.
 * It gives up at [PATIENCE] times as long as that should take. Whether it got there.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.digTowards(target: BlockPos, isThere: Predicate<BlockPos>): Boolean {
    val player = body.player
    val start = digStart(target)
    if (start != player.blockPosition() && goTo(Vec3.atBottomCenterOf(start), 1.0) != Ending.ARRIVED) return false
    val givesUpAt = ticks + (ticksToDig(target) * PATIENCE).toLong() + WALK_LIMIT
    val isOver = Predicate<BlockPos> { isThere.test(it) || ticks >= givesUpAt }
    repeat(MAX_CAVES) {
        if (digOn(target, isOver) || !walkOn(target)) return isThere.test(player.blockPosition())
    }
    return false
}

private suspend fun Agent.walkOn(target: BlockPos): Boolean {
    val feet = body.player.blockPosition()
    if (isHaunted(body.level, target)) return false
    if (!feet.closerThan(target, CAVE_WIDTH.toDouble())) return crossCave(target) || climbAside(target)
    goTo(Vec3.atBottomCenterOf(target.above()), 3.0)
    return false
}

private suspend fun Agent.digOn(target: BlockPos, isThere: Predicate<BlockPos>): Boolean {
    val player = body.player
    var nearest = Int.MAX_VALUE
    var stalls = 0
    while (player.isAlive && pickaxeTier() > 0 && stalls < MAX_STALLS) {
        val feet = player.blockPosition()
        if (isThere.test(feet)) return true
        val left = feet.distManhattan(target)
        if (left < nearest) stalls = 0 else stalls++
        nearest = minOf(nearest, left)
        if (!digLeg(feet, target, stalls) { !isThere.test(it) }) break
    }
    return isThere.test(player.blockPosition())
}

private suspend fun Agent.digLeg(feet: BlockPos, target: BlockPos, stalls: Int, goesOn: Predicate<BlockPos>): Boolean {
    val down = feet.y - target.y
    if (down > 0 && stalls == 0 && digShaft(down, onStep = goesOn) > 0) return true
    val ways = Direction.Plane.HORIZONTAL.map { it to it.blocksTo(feet, target) }.sortedByDescending { it.second }
    val isLevel = ways.first().second <= 0
    return down < 0 && (isLevel || stalls > 0) && ways.any { (side, _) -> digStairsUp(side, -down) > 0 } ||
        ways.any { (side, blocks) ->
            digTunnel(side, if (blocks > 0) blocks else DETOUR, goesOn) > 0
        }
}

private fun Direction.blocksTo(from: BlockPos, to: BlockPos): Int =
    (to.x - from.x) * stepX + (to.z - from.z) * stepZ

/**
 * Where a way dug to [target] starts: where the player stands, or on the surface beside the spot over it, as it walks
 * several times as fast as it digs; where the way down stays clear of caves if there is such a spot.
 *
 * @agent claude-opus-5-6
 */
internal fun Agent.digStart(target: BlockPos): BlockPos {
    val starts = digStarts(target)
    return starts.firstOrNull { isWayClosed(body.level, it, target) } ?: starts.first()
}

private fun Agent.digStarts(target: BlockPos): List<BlockPos> {
    val feet = body.player.blockPosition()
    if (depth() > SURFACE || feet.y <= target.y) return listOf(feet)
    val offsets = listOf(-FARTHER, -BESIDE, 0, BESIDE, FARTHER)
    return offsets.flatMap { dx -> offsets.map { dz -> target.offset(dx, 0, dz) } }.filter { it != target }
        .map { BlockPos(it.x, body.level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, it.x, it.z), it.z) }
        .filter { body.level.getFluidState(it.below()).isEmpty && it.y > feet.y - RAVINE }
        .sortedBy { ticksToDig(feet, it, target) }.ifEmpty { listOf(feet) }
}

/**
 * About how many ticks the way to [target] takes, walked over the surface and dug from there.
 *
 * @agent claude-opus-5-6
 */
internal fun Agent.ticksToDig(target: BlockPos): Double {
    val feet = body.player.blockPosition()
    return ticksToDig(feet, digStarts(target).first(), target)
}

private fun ticksToDig(feet: BlockPos, start: BlockPos, target: BlockPos): Double =
    hypot((start.x - feet.x).toDouble(), (start.z - feet.z).toDouble()) * WALK_TICKS +
        abs(start.y - target.y) * (if (target.y > start.y) STAIR_TICKS else SHAFT_TICKS) +
        (abs(start.x - target.x) + abs(start.z - target.z)) * TUNNEL_TICKS

/**
 * The straight legs [digTowards] takes from [from] to [to], a cell every other block.
 *
 * @agent claude-opus-5-6
 */
internal fun digWay(from: BlockPos, to: BlockPos): List<BlockPos> {
    val floor = BlockPos(from.x, to.y, from.z)
    val isAlongX = abs(to.x - from.x) >= abs(to.z - from.z)
    val corner = if (isAlongX) BlockPos(to.x, to.y, from.z) else BlockPos(from.x, to.y, to.z)
    return listOf(from to floor, floor to corner, corner to to).flatMap { (start, end) ->
        val length = start.distManhattan(end)
        (2..length step 2).map { step ->
            BlockPos(
                start.x + (end.x - start.x) * step / length,
                start.y + (end.y - start.y) * step / length,
                start.z + (end.z - start.z) * step / length,
            )
        }
    }
}

private const val SURFACE = 4

/**
 * So far below where it stands, the surface is the bottom of a ravine, where monsters live by day.
 */
private const val RAVINE = 12
private const val BESIDE = 4
private const val FARTHER = 12
private const val WALK_TICKS = 6.0
private const val SHAFT_TICKS = 21.0
internal const val STAIR_TICKS = 60.0
private const val TUNNEL_TICKS = 40.0
private const val DETOUR = 4
private const val PATIENCE = 3
private const val WALK_LIMIT = 200
private const val MAX_STALLS = 4
private const val MAX_CAVES = 6
