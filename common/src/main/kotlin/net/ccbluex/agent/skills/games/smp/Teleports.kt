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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.clickMenuSteps
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.tickConditional
import java.util.function.BooleanSupplier

/**
 * @agent gemini-4-neon
 */
internal fun Session.setServerHome(pos: BlockPos) {
    val command = senses.commands.teleport.setHome ?: return
    if (senses.isCombatTagged) return
    senses.sendCommand(command)
    if (senses.commands.teleport.confirmSetHomeTwice) senses.sendCommand(command)
    senses.onHomeSet(pos)
}

/**
 * @agent claude-opus-5-6
 */
internal fun Session.canTeleport(command: String?): Boolean {
    if (command.isNullOrBlank() || senses.teleportCooldownTicks > 0) return false
    if (senses.isCombatTagged) record(Stat.COMMANDS_HELD_BACK)
    return !senses.isCombatTagged
}

/**
 * Sends [command], clicks through its [menu] and stands still until the server moves the bot; false when it does not.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.teleport(command: String?, menu: List<MenuButton> = emptyList()): Boolean {
    if (command == null || !canTeleport(command)) return false
    val player = agent.body.player
    val origin = player.position()
    val health = player.health
    defense.isTeleportCancelled = false
    val isAborted = BooleanSupplier {
        isHit || defense.isTeleportCancelled || senses.isCombatTagged || !player.isAlive || player.health < health
    }
    agent.standStill()
    val isSent = if (menu.isEmpty()) {
        senses.sendCommand(command)
        true
    } else {
        val open = Runnable { senses.sendCommand(command) }
        agent.clickMenuSteps(open, menu, MenuSpec(confirm = null), isAborted) is MenuOutcome.Succeeded
    }
    var hasArrived = false
    if (isSent) {
        tickConditional(options.teleport.warmupTicks + 60) {
            agent.takeMovement()
            val distance = player.position().distanceTo(origin)
            hasArrived = distance >= options.teleport.arrivalDistance && !isAborted.asBoolean
            hasArrived || isAborted.asBoolean || distance > options.teleport.moveTolerance
        }
    }
    record(if (hasArrived) Stat.TELEPORTS else Stat.TELEPORTS_ABORTED)
    if (hasArrived) settle()
    return hasArrived
}

private suspend fun Session.settle() {
    val player = agent.body.player
    var grounded = 0
    tickConditional(options.teleport.settleTicks * 2) {
        agent.takeMovement()
        val isGrounded = player.onGround() && agent.body.level.isLoaded(player.blockPosition())
        grounded = if (isGrounded) grounded + 1 else 0
        !player.isAlive || grounded >= options.teleport.settleTicks
    }
}
