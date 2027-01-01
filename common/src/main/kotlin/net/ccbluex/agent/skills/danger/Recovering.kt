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
import net.ccbluex.agent.navigation.FED
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gather.depth
import net.ccbluex.agent.skills.gather.digShaft
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.night.digIn
import net.ccbluex.agent.skills.night.digOut
import net.ccbluex.agent.skills.night.wallIn
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.entity.Inventory

/**
 * Shuts itself in where it stands and waits until it has [health] again, or for a short while when it is too hungry to
 * heal, then digs on down where that is safe, out of reach of what waits outside, else itself free. False when it could
 * not close the walls.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.recover(health: Float = 16f, maxTicks: Int = 1_200): Boolean {
    val player = body.player
    listener.step("shutting itself in to heal")
    val isShut = pickaxeTier() > 0 && digIn() || wallIn(listOf(player.blockPosition()))
    if (!isShut) return false
    tickUntil { ticks ->
        takeMovement()
        val limit = if (canHeal()) maxTicks else maxTicks / 6
        !player.isAlive || player.health >= health || ticks >= limit
    }
    return depth() > ESCAPE_LEVELS && digShaft(ESCAPE_LEVELS) { true } > 0 || digOut()
}

private fun Agent.canHeal(): Boolean {
    val player = body.player
    return player.foodData.foodLevel >= FED ||
        (0 until Inventory.INVENTORY_SIZE).any { Eat.isFood(player.inventory.getItem(it)) }
}

private const val ESCAPE_LEVELS = 6
