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

package net.ccbluex.agent.skills.night

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.canHarvest
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.isSafeToOpen
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.Inventory
import kotlin.math.abs

private const val MAX_ENCLOSED_CELLS = 6

/**
 * Whether the agent stands shut inside an enclosed, roofed space up to six floor cells wide.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public fun Agent.isShutIn(): Boolean =
    enclosedRoom(body.level, body.player.blockPosition(), requireRoof = true) != null

/**
 * Whether the agent is horizontally boxed in within a space up to six floor cells wide.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public fun Agent.isWalledIn(): Boolean =
    enclosedRoom(body.level, body.player.blockPosition(), requireRoof = false) != null

/**
 * Whether the agent is at least [depth] blocks below the solid surface directly overhead.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.isUnderground(depth: Int = 4): Boolean {
    val feet = body.player.blockPosition()
    val surface = body.level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, feet.x, feet.z)
    return surface - feet.y >= depth
}

/**
 * Digs out of an enclosed room of up to six cells: searches each wall and one-block step up or down around it,
 * checks breakability, beds, fluids and falling blocks on the cleared cells, and walks out into the exit.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.digOut(): Boolean {
    val level = body.level
    val start = body.player.blockPosition()
    val room = enclosedRoom(level, start, requireRoof = false) ?: setOf(start)
    val exits = digOutExits(room)
    for (exit in exits) {
        if (!body.player.isAlive) return false
        if (body.player.blockPosition() != exit.stand &&
            goTo(Vec3.atBottomCenterOf(exit.stand), 0.4) != Ending.ARRIVED
        ) {
            continue
        }
        if (clearAndStep(exit)) return true
    }
    return false
}

internal fun Agent.sealingBlockSlot(): Int {
    val inventory = body.player.inventory
    val breakable = navigator.options.breakableBlocks
    val slots = (0 until Inventory.INVENTORY_SIZE).filter { isBuildingBlock(inventory.getItem(it)) }
        .sortedBy { navigator.options.placeableBlocks.isPlaceable(inventory.getItem(it)).not() }
    val states = slots.map { it to inventory.getItem(it).item.block?.defaultBlockState() }
    return states.firstOrNull { (_, state) ->
        state != null && breakable.isBreakable(state) && canHarvest(state)
    }?.first
        ?: states.firstOrNull { (_, state) -> state != null && breakable.isBreakable(state) }?.first
        ?: slots.firstOrNull()
        ?: -1
}

private data class DigExit(
    val stand: BlockPos,
    val toBreak: List<BlockPos>,
    val destination: BlockPos,
    val opensOut: Boolean,
    val dy: Int,
)

private fun Agent.digOutExits(room: Set<BlockPos>): List<DigExit> {
    val exits = ArrayList<DigExit>()
    for (cell in room) {
        for (dir in Direction.Plane.HORIZONTAL) {
            val wall = cell.relative(dir)
            if (wall in room) continue
            for (dy in intArrayOf(0, 1, -1)) {
                candidateExit(room, cell, dir, wall, dy)?.let(exits::add)
            }
        }
    }
    return exits.sortedWith(compareByDescending<DigExit> { it.opensOut }.thenBy { abs(it.dy) })
}

private fun Agent.candidateExit(
    room: Set<BlockPos>,
    cell: BlockPos,
    dir: Direction,
    wall: BlockPos,
    dy: Int,
): DigExit? {
    val level = body.level
    val stepFloor = wall.offset(0, dy - 1, 0)
    if (!level.getBlockState(stepFloor).isFaceSturdy(level, stepFloor, Direction.UP) ||
        !level.getFluidState(stepFloor).isEmpty
    ) {
        return null
    }
    val toBreak = exitBlocksToClear(cell, wall, dy)
    if (!areExitBlocksSafe(toBreak, stepFloor)) return null
    val beyond = wall.relative(dir).offset(0, dy, 0)
    val opensOut = beyond !in room && isPassableRoom(level, beyond)
    val destination = if (opensOut) beyond else wall.offset(0, dy, 0)
    return DigExit(cell, toBreak, destination, opensOut, dy)
}

private fun Agent.exitBlocksToClear(cell: BlockPos, wall: BlockPos, dy: Int): List<BlockPos> = when (dy) {
    1 -> listOf(cell.above(2), wall.above(2), wall.above())
    -1 -> listOf(wall.above(), wall, wall.below())
    else -> listOf(wall.above(), wall)
}

private fun Agent.areExitBlocksSafe(cells: List<BlockPos>, floor: BlockPos): Boolean {
    val level = body.level
    val breakable = navigator.options.breakableBlocks
    if (level.getBlockState(floor).`is`(BlockKind.BED)) return false
    val validBlocks = cells.all { pos ->
        val state = level.getBlockState(pos)
        !state.`is`(BlockKind.BED) &&
            (state.isAir || state.canBeReplaced() || breakable.isBreakable(state))
    }
    return validBlocks && isSafeToOpen(level, cells)
}

private suspend fun Agent.clearAndStep(exit: DigExit): Boolean {
    val level = body.level
    for (pos in exit.toBreak) {
        val state = level.getBlockState(pos)
        if (!state.isAir && !dig(pos, forDrops = false)) return false
    }
    return goTo(Vec3.atBottomCenterOf(exit.destination), 0.4) == Ending.ARRIVED
}

internal fun enclosedRoom(
    level: Level,
    start: BlockPos,
    maxCells: Int = MAX_ENCLOSED_CELLS,
    requireRoof: Boolean = true,
): Set<BlockPos>? {
    val visited = LinkedHashSet<BlockPos>()
    val queue = ArrayDeque<BlockPos>()
    visited.add(start)
    queue.add(start)
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        if (requireRoof && !hasRoof(level, current)) return null
        if (!visitNeighbors(level, current, maxCells, visited, queue)) return null
    }
    return visited
}

/**
 * @agent gemini-4-neon
 */
private fun visitNeighbors(
    level: Level,
    current: BlockPos,
    maxCells: Int,
    visited: MutableSet<BlockPos>,
    queue: ArrayDeque<BlockPos>,
): Boolean {
    for (dir in Direction.Plane.HORIZONTAL) {
        for (dy in intArrayOf(0, 1, -1)) {
            val neighbor = stepNeighbor(level, current, dir, dy) ?: continue
            if (neighbor in visited) continue
            if (visited.size >= maxCells) return false
            visited.add(neighbor)
            queue.add(neighbor)
        }
    }
    return true
}

private fun stepNeighbor(level: BlockGetter, current: BlockPos, dir: Direction, dy: Int): BlockPos? {
    val next = current.relative(dir).offset(0, dy, 0)
    if (!isPassableRoom(level, next)) return null
    val headroomOk = when (dy) {
        1 -> level.getBlockState(current.above(2)).getCollisionShape(level, current.above(2)).isEmpty
        -1 -> level.getBlockState(next.above(2)).getCollisionShape(level, next.above(2)).isEmpty
        else -> true
    }
    return next.takeIf { headroomOk }
}

private fun hasRoof(level: BlockGetter, feet: BlockPos): Boolean =
    !level.getBlockState(feet.above(2)).getCollisionShape(level, feet.above(2)).isEmpty ||
        !level.getBlockState(feet.above(3)).getCollisionShape(level, feet.above(3)).isEmpty

private fun isPassableRoom(level: BlockGetter, feet: BlockPos): Boolean =
    level.getBlockState(feet).getCollisionShape(level, feet).isEmpty &&
        level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty &&
        level.getFluidState(feet).isEmpty &&
        level.getFluidState(feet.above()).isEmpty
