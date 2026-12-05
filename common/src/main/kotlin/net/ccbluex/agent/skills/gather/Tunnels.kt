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

import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.math.Vec3
import java.util.function.Predicate

/**
 * Digs a staircase [steps] steps down towards [direction], one block forward and one down each, as a player mines
 * down without falling into what lies below: where a cave opens under a step it closes the floor with a carried
 * block. Stops before a fluid, blocks that would fall in, or blocks the navigator's options keep it from breaking, and
 * once it carries no pickaxe. How many steps it went down.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.digStairsDown(direction: Direction, steps: Int): Int {
    for (step in 0 until steps) {
        if (pickaxeTier() == 0) return step
        val next = body.player.blockPosition().relative(direction).below()
        if (!digStep(listOf(next.above(2), next.above(), next), next, "staircase")) return step
    }
    return steps
}

/**
 * Digs [cells] out and walks into [next], the lowest of them; where a cave opens under it, it first closes the floor
 * with a carried block, as a player bridges it. False, saying why, when that was not safe, the navigator's options
 * keep it from breaking a cell, a dig or the block failed, or the walk did not get there.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.digStep(cells: List<BlockPos>, next: BlockPos, what: String): Boolean {
    val level = body.level
    val floor = next.below()
    fun block() = (0 until 36).firstOrNull { isBuildingBlock(body.player.inventory.getItem(it)) }
    val bridges = level.getBlockState(floor).canBeReplaced() && level.getFluidState(floor).isEmpty && block() != null
    cells.firstOrNull { !mayBreak(it) }?.let {
        listener.step("stopped the $what before ${next.toShortString()}: may not break ${level.getBlockState(it)}")
        return false
    }
    if (!(if (bridges) isSafeToOpen(level, cells) else isSafeToDig(level, cells, floor))) {
        val why = when {
            level.getBlockState(cells.maxBy { it.y }.above()).`is`(BlockKind.FALLING) -> "it would fall in"
            !isSafeToOpen(level, cells) -> "a fluid near"
            else -> "no floor"
        }
        listener.step("stopped the $what before ${next.toShortString()}: $why")
        return false
    }
    for (cell in cells) {
        if (!dig(cell, forDrops = false)) return false
    }
    if (bridges) {
        val block = block()
        if (block == null || !placeBlock(block, floor) || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
            listener.step("stopped the $what before ${next.toShortString()}: could not close the floor")
            return false
        }
    }
    val ending = goTo(Vec3.atBottomCenterOf(next), 0.4)
    if (ending != Ending.ARRIVED) {
        listener.step("stopped the $what before ${next.toShortString()}: $ending at ${body.player.position()}")
        return false
    }
    return true
}

/**
 * Digs a staircase [steps] steps up towards [direction], one block forward and one up each, by hand when it carries
 * no pickaxe; stops before a fluid, blocks that would fall in, or blocks the navigator's options keep it from
 * breaking. How many steps it went up.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.digStairsUp(direction: Direction, steps: Int): Int {
    for (step in 0 until steps) {
        val feet = body.player.blockPosition()
        val next = feet.relative(direction).above()
        val cells = listOf(feet.above(2), next.above(), next)
        if (!isSafeToDig(body.level, cells, next.below()) || !cells.all { mayBreak(it) }) return step
        for (cell in cells) {
            if (!body.level.getBlockState(cell).isAir && !dig(cell, forDrops = false)) return step
        }
        val ending = goTo(Vec3.atBottomCenterOf(next), 0.4)
        if (ending != Ending.ARRIVED) {
            listener.step("stopped the staircase before ${next.toShortString()}: $ending at ${body.player.position()}")
            return step
        }
    }
    return steps
}

/**
 * Digs a tunnel two blocks high [length] blocks towards [direction] at the feet's level, closing the floor with a
 * carried block where a cave opens under it; stops before fluids and blocks the navigator's options keep it from
 * breaking, and once it carries no pickaxe; how many blocks it got along. [onStep] hears each new cell and says
 * whether to go on, so the caller can look at the walls.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public suspend fun Agent.digTunnel(direction: Direction, length: Int, onStep: Predicate<BlockPos>): Int {
    for (step in 0 until length) {
        if (pickaxeTier() == 0) return step
        val next = body.player.blockPosition().relative(direction)
        if (!digStep(listOf(next.above(), next), next, "tunnel")) return step
        if (!onStep.test(next)) return step + 1
    }
    return length
}

/**
 * Whether the navigator's options let the agent break [cell] unless it is open already; grass, flowers and snow a
 * step goes through are no player's build.
 *
 * @agent claude-opus-5-5
 */
private fun Agent.mayBreak(cell: BlockPos): Boolean {
    val state = body.level.getBlockState(cell)
    return state.isAir || state.canBeReplaced() || navigator.options.breakableBlocks.isBreakable(state)
}

/**
 * Whether [cells] can be dug out: none holds or touches a fluid, nothing above them falls, and [floor] holds the
 * player.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
public fun isSafeToDig(level: BlockGetter, cells: List<BlockPos>, floor: BlockPos): Boolean =
    level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP) && level.getFluidState(floor).isEmpty &&
        isSafeToOpen(level, cells)

/**
 * Whether [cells] can be dug out whatever lies under them: none holds or touches a fluid and nothing above them falls.
 *
 * @agent claude-opus-5-5
 */
internal fun isSafeToOpen(level: BlockGetter, cells: List<BlockPos>): Boolean {
    val top = cells.maxBy { it.y }
    if (level.getBlockState(top.above()).`is`(BlockKind.FALLING)) return false
    return cells.all { cell ->
        level.getFluidState(cell).isEmpty && Direction.entries.all { level.getFluidState(cell.relative(it)).isEmpty }
    }
}
