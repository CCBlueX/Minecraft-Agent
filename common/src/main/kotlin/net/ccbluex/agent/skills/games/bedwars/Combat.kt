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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.closeOpenContainer
import net.ccbluex.agent.skills.games.WayCost
import net.ccbluex.agent.world.entity.Player

/**
 * Fights [enemy] this tick, through the fight ability; without one the agent only stops what it was doing.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.fight(enemy: Player) {
    stopDigging()
    purchasing = null
    plan.bridge(game, null)
    agent.body.closeOpenContainer()
    goal = "Fighting " + enemy.scoreboardName
    val fight = agent.skills.fight ?: return
    fighting = true
    if (!engaged || fight.target !== enemy) {
        fight.engage(enemy)
        agent.listener.engaged(enemy)
    }
    engaged = true
    if (activity == Activity.RUSH && isStandoff(enemy)) {
        stand()
        return
    }
    if (isOpenGroundToward(enemy.position())) {
        agent.walkTo(enemy.position(), 0.0)
    } else {
        agent.takeMovement()
    }
}

/**
 * Whether the step toward [point] has ground ahead and to both sides of it: never out onto a bridge or along an
 * edge in a fight, where a hit knocks the agent into the void.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.isOpenGroundToward(point: Vec3): Boolean {
    val here = self.position()
    val way = point.subtract(here).horizontal()
    if (way.lengthSqr() < 1.0E-3) return true
    val ahead = here.add(way.normalize())
    val side = Vec3(-way.z, 0.0, way.x).normalize()
    val terrain = terrain()
    return listOf(ahead, ahead.add(side), ahead.subtract(side)).none {
        WayCost.isVoidBelow(terrain, it.x, it.y + 0.5, it.z)
    }
}

/**
 * Stops fighting, so the activity moves the agent again.
 *
 * @agent claude-opus-5-5
 */
internal fun Activities.stand() {
    if (!engaged) return
    engaged = false
    agent.skills.fight?.disengage()
}
