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
package net.ccbluex.agent.skills.danger

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.FED
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gather.depth
import net.ccbluex.agent.skills.gather.digShaft
import net.ccbluex.agent.skills.gather.hasFallingAbove
import net.ccbluex.agent.skills.gather.isSafeToOpen
import net.ccbluex.agent.skills.gather.mayBreak
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.night.digIn
import net.ccbluex.agent.skills.night.digOut
import net.ccbluex.agent.skills.night.waitForMorning
import net.ccbluex.agent.skills.night.wallCells
import net.ccbluex.agent.skills.night.wallIn
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.entity.Inventory

/**
 * Shuts itself in where it stands and waits until it has [health] again, or when it is too hungry to heal for a short
 * while, at night on the surface for the morning. Then it digs on down where that is safe, out of reach of what waits
 * outside, else itself free. False when it could not close the walls.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.recover(health: Float = 16f, maxTicks: Int = 1_200): Boolean {
    val player = body.player
    listener.step("shutting itself in to heal")
    takeCover()
    if (!shutIn()) return false
    if (!canHeal() && depth() <= ESCAPE_LEVELS && body.level.isDarkOutside) waitForMorning()
    tickUntil { ticks ->
        takeMovement()
        val limit = if (canHeal()) maxTicks else maxTicks / 6
        !player.isAlive || player.health >= health || ticks >= limit
    }
    return depth() > ESCAPE_LEVELS && digShaft(ESCAPE_LEVELS) { true } > 0 || digOut()
}

/**
 * In a tunnel it closes both ends, which is quicker than a hole to dig; in the open walls without a roof will do.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.shutIn(): Boolean {
    val feet = body.player.blockPosition()
    val isInTunnel = wallCells(body.level, listOf(feet)).size <= TUNNEL_ENDS
    if (isInTunnel && wallIn(listOf(feet)) || pickaxeTier() > 0 && (burrow() || digIn())) return true
    val stand = body.player.blockPosition()
    return wallIn(listOf(stand)) || wallCells(body.level, listOf(stand)).all { it.y > stand.y + 1 }
}

/**
 * Digs into a wall it stands at and closes the rock behind itself, as the edge of a cave has no ground to dig into and
 * nothing to build against.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.burrow(): Boolean {
    val feet = body.player.blockPosition()
    val cell = Direction.Plane.HORIZONTAL.map(feet::relative).firstOrNull(::canBurrow) ?: return false
    return dig(cell.above(), forDrops = false) && dig(cell, forDrops = false) &&
        goTo(Vec3.atBottomCenterOf(cell), 0.3) == Ending.ARRIVED && wallIn(listOf(cell))
}

private fun Agent.canBurrow(cell: BlockPos): Boolean {
    val level = body.level
    val cells = listOf(cell, cell.above())
    val feet = body.player.blockPosition()
    return cells.all { level.getBlockState(it).isFaceSturdy(level, it, Direction.UP) && mayBreak(it) } &&
        !hasFallingAbove(level, cells) && isSafeToOpen(level, cells) &&
        wallCells(level, listOf(cell)).all { it == feet || it == feet.above() }
}

private fun Agent.canHeal(): Boolean {
    val player = body.player
    return player.foodData.foodLevel >= FED ||
        (0 until Inventory.INVENTORY_SIZE).any { Eat.isFood(player.inventory.getItem(it)) }
}

private const val ESCAPE_LEVELS = 6
private const val TUNNEL_ENDS = 4
