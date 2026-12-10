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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.buildingBlocks
import net.ccbluex.agent.skills.games.TravelStep
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.waitTicks
import kotlin.math.hypot

private const val HOLD_STRETCH = 200
private const val STAND_OUT = 1.2
private const val WALL_HALF = 2
private const val WALL_DISTANCE = 3
private const val WALL_HEIGHT = 2
private const val WALL_BLOCKS = 24
private const val PLACE_REACH = 4.2
private const val BACK_WITHIN = 1.5
private const val STAND_WITHIN = 1.0

/**
 * On its island the agent holds where it stands, behind a wall towards the nearest enemy; elsewhere it heads back
 * first. With [counts], the ticks count against the hold budget and the plan is weighed again after a while; without,
 * as when it backs off to heal, the wall turns with the enemy and goes up with any blocks it has, out of their sight.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Round.holdSpot(what: String, counts: Boolean): Any? {
    val since = ticks
    var wallBase: BlockPos? = null
    var wall: List<BlockPos> = emptyList()
    val skippedCells = HashSet<BlockPos>()
    while (true) {
        if (counts) {
            heldTicks++
            if (ticks - since > HOLD_STRETCH) decideAt = minOf(decideAt, ticks)
        }
        val base = holdBase()
        if (base == null) {
            goal = "Going back to its island"
            waitTicks(1)
            continue
        }
        val facing = holdFacing(player.position())
        val (dx, dz) = direction(base, facing)
        val baseBlock = BlockPos.containing(base)
        if (baseBlock != wallBase || !counts) {
            wallBase = baseBlock
            wall = wallCells(base, dx, dz)
            skippedCells.clear()
        }
        val stand = base.add(dx * STAND_OUT, 0.0, dz * STAND_OUT)
        stepStandOrBuild(stand, wall, skippedCells, facing, what, counts)
    }
}

private fun Round.holdBase(): Vec3? {
    val here = player.position()
    if (here.horizontalDistanceTo(island) <= SkyWars.ISLAND_RADIUS) return island
    if (onIsland(here) || step(island, BACK_WITHIN, "island", "its island") != TravelStep.MOVING) return here
    return null
}

private fun Round.holdFacing(here: Vec3): Vec3 =
    enemies().minByOrNull { it.distanceToSqr(player) }?.position() ?: middle() ?: here.add(player.lookAngle)

private suspend fun Round.stepStandOrBuild(
    stand: Vec3,
    wall: List<BlockPos>,
    skippedCells: MutableSet<BlockPos>,
    facing: Vec3,
    what: String,
    counts: Boolean,
) {
    if (player.position().horizontalDistanceTo(stand) > STAND_WITHIN) {
        agent.walkTo(stand, STAND_WITHIN)
        goal = what
        waitTicks(1)
        return
    }
    val cell = wall.firstOrNull { it !in skippedCells && canPlaceAt(it) }
    val slot = if (cell != null && player.inventory.buildingBlocks() >= if (counts) WALL_BLOCKS else 1) {
        player.inventory.slotOf(ItemMatch(::isBuildingBlock))
    } else {
        -1
    }
    if (cell != null && slot >= 0) {
        goal = "Building a wall"
        if (!agent.placeBlock(slot, cell)) skippedCells += cell
        return
    }
    goal = what
    agent.takeMovement()
    val eye = player.eyePosition
    val yaw = ViewRotation.fromVector(facing.subtract(eye)).yRot
    agent.body.look(ViewRotation(yaw, player.xRot), LookPurpose.AIM)
    waitTicks(1)
}

/**
 * @agent claude-opus-5-5
 */
private fun direction(base: Vec3, facing: Vec3): Pair<Double, Double> {
    val dx = facing.x - base.x
    val dz = facing.z - base.z
    val length = hypot(dx, dz)
    return if (length < 0.001) 1.0 to 0.0 else dx / length to dz / length
}

/**
 * A wall [WALL_HALF] to each side, [WALL_HEIGHT] high, [WALL_DISTANCE] ahead of [base] towards the facing.
 *
 * @agent claude-opus-5-5
 */
private fun Round.wallCells(base: Vec3, dx: Double, dz: Double): List<BlockPos> {
    val feetY = Mth.floor(player.y)
    return (0 until WALL_HEIGHT).flatMap { height ->
        (-WALL_HALF..WALL_HALF).map { side ->
            val x = base.x + dx * WALL_DISTANCE - dz * side
            val z = base.z + dz * WALL_DISTANCE + dx * side
            BlockPos(Mth.floor(x), feetY + height, Mth.floor(z))
        }
    }
}

/**
 * @agent claude-opus-5-5
 */
private fun Round.canPlaceAt(cell: BlockPos): Boolean {
    val terrain = terrain
    return terrain.isPassable(cell.x, cell.y, cell.z) && !terrain.isPassable(cell.x, cell.y - 1, cell.z) &&
        player.eyePosition.distanceTo(Vec3.atCenterOf(cell)) <= PLACE_REACH
}
