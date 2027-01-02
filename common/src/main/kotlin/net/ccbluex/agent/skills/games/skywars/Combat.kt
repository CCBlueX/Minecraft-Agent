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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.closeOpenContainer
import net.ccbluex.agent.skills.fight.OutnumberedPlan
import net.ccbluex.agent.skills.games.holdWeapon
import net.ccbluex.agent.world.entity.Player

/**
 * Handles one tick of Sky Wars combat: outnumbered retreats, bridge-end guarding, and direct engagements while holding
 * active melee trades and attackers steady without resetting the fight reaction timer.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Round.tickCombat(): Boolean {
    (outnumbered.plan as? OutnumberedPlan.Retreat)?.let {
        retreat(it.point)
        return true
    }
    if (agent.skills.fight == null) return false
    val attacker = targets.lastAttacker(Threats.ATTACKER_TICKS)
    val enemy = threats.pick()
    val rusher = rusher()
    val keepEnemy = enemy != null && (
        enemy === attacker ||
            enemy.position().horizontalDistanceTo(player.position()) <= Threats.MELEE ||
            enemy === rusher?.first && Threats.canShoot(player)
        )
    return when {
        rusher != null && !keepEnemy -> {
            guard(rusher.first, rusher.second)
            true
        }
        enemy != null -> {
            fight(enemy)
            true
        }
        else -> false
    }
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Round.release() {
    if (engaged == null) return
    engaged = null
    agent.skills.fight?.disengage()
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Round.fight(enemy: Player) {
    dropPlan()
    decideAt = ticks
    val fight = agent.skills.fight ?: return
    if (agent.body.containerMenu != null) agent.body.closeContainer()
    fight.engage(enemy)
    if (engaged !== enemy) {
        engaged = enemy
        agent.listener.engaged(enemy)
    }
    enterPhase("Fighting")
    goal = "Fighting " + enemy.scoreboardName
}

/**
 * Waits on solid ground at [end] for [rusher], who comes over a bridge, facing it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Round.guard(rusher: Player, end: Vec3) {
    dropPlan()
    release()
    decideAt = ticks
    if (agent.body.containerMenu != null) agent.body.closeContainer()
    agent.holdWeapon()
    if (player.position().horizontalDistanceTo(end) > Round.END_WITHIN) {
        agent.walkTo(end, Round.END_WITHIN)
    } else {
        agent.takeMovement()
        val eye = player.eyePosition
        agent.body.look(ViewRotation.fromVector(rusher.eyePosition.subtract(eye)), LookPurpose.AIM)
    }
    goal = "Waiting for ${rusher.scoreboardName} at the bridge end"
    enterPhase("Guarding its bridge")
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Round.retreat(point: Vec3) {
    dropPlan()
    release()
    decideAt = ticks
    agent.body.closeOpenContainer()
    agent.walkTo(point, Round.RETREAT_RADIUS)
    enterPhase("Retreating")
    goal = "Backing away from a group"
}
