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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.build.isBuilt
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.night.digIn
import net.ccbluex.agent.skills.night.isShutIn
import net.ccbluex.agent.skills.night.shelter
import net.ccbluex.agent.skills.night.waitForMorning
import net.ccbluex.agent.tick.waitTicks
import java.util.EnumSet

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val evacuate = task(Tasks.EVACUATE, retryTicks = 0, canUse = { bases.isEvacuating }) { evacuate() }

/**
 * @agent claude-opus-5-6
 */
internal fun Session.shouldRetreatHome(): Boolean {
    val home = bases.home ?: return false
    if (senses.commands.teleport.home == null) return false
    if (home.closerToCenterThan(agent.body.player.position(), 16.0)) {
        defense.needsHome = false
        return false
    }
    return defense.needsHome ||
        options.mode == Mode.LIFESTEAL && (senses.hearts ?: Int.MAX_VALUE) <= options.lifesteal.criticalHearts
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val retreatHome = task("RetreatHome", retryTicks = 0, canUse = { shouldRetreatHome() }) {
    if (!teleport(senses.commands.teleport.home)) {
        waitTicks(20)
        return@task 0
    }
    defense.needsHome = false
    1
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val bankHearts = task(
    "BankingHearts",
    canUse = {
        options.mode == Mode.LIFESTEAL && senses.commands.utility.withdrawHeart != null &&
            (senses.hearts ?: 0) > options.lifesteal.safeHeartBuffer
    },
) {
    val command = senses.commands.utility.withdrawHeart ?: return@task 0
    if (senses.isCombatTagged) {
        record(Stat.COMMANDS_HELD_BACK)
        return@task 0
    }
    senses.sendCommand(command)
    waitTicks(5)
    stashValuables(stash.chest)
    1
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val leaveSpawn = task(
    "LeavingSpawn",
    retryTicks = 0,
    canUse = { senses.isInSpawn && bases.failedExits < options.teleport.maxAttempts },
) {
    if (senses.serverHome != null && teleport(senses.commands.teleport.home)) return@task 1
    val exit = randomTeleport(bases.dimension)
    val isHeldBack = exit != null && !canTeleport(exit.command)
    if (!isHeldBack && teleport(exit?.command, exit?.menu.orEmpty())) {
        bases.failedExits = 0
        bases.landing = agent.body.player.blockPosition()
        return@task 1
    }
    if (!isHeldBack) bases.failedExits++
    waitTicks(1)
    0
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val buildBase = task(
    "BuildingBase",
    retryTicks = 0,
    canUse = { bases.home == null && !senses.isInSpawn && bases.landing != null && !bases.isBuilt },
) {
    val built = buildHiddenBase(bases.landing ?: return@task 0)
    if (built == null) {
        waitTicks(20)
        return@task 0
    }
    bases.settle(built)
    1
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val stashValuables = task(
    "Stashing",
    roles = EnumSet.of(Role.GENERAL, Role.TRADER, Role.WATCHER),
    canUse = { canStash() },
) { stashValuables(stash.chest) }

/**
 * @agent claude-opus-5-6
 */
internal val shelter = task(
    "Sheltering",
    roles = EnumSet.of(Role.GENERAL),
    canUse = { agent.body.level.isDarkOutside && !agent.isShutIn() },
) {
    if (agent.shelter()) agent.waitForMorning()
    1
}
