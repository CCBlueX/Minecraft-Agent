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

import net.ccbluex.agent.world.entity.Player

/**
 * Tracks stalemates on a rush and players temporarily left alone after one.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Standoff {

    private var opponent: Player? = null
    private var since = 0L
    private var seenAt = 0L
    private var distance = 0.0
    private val ignored = HashMap<String, Long>()

    fun ignore(name: String, until: Long) {
        ignored[name] = until
    }

    fun unignore(name: String) {
        ignored -= name
    }

    fun isIgnored(self: Player, enemy: Player, tick: Long): Boolean =
        (ignored[enemy.scoreboardName] ?: 0L) > tick && self.distanceTo(enemy) > Threats.MELEE

    /**
     * Whether the fight with [enemy] on a rush went nowhere for [Activities.STANDOFF_TICKS], no hit landed and no
     * step closer, as with one across a gap or up a tower: then it is left alone for [Activities.IGNORE_TICKS].
     */
    fun isStandoff(activities: Activities, enemy: Player): Boolean {
        val currentDistance = activities.self.distanceTo(enemy).toDouble()
        val seen = seenAt
        val tick = activities.tick
        seenAt = tick
        if (enemy !== opponent || tick - seen > 40 || enemy.hurtTime > 0 || currentDistance < distance - 1) {
            opponent = enemy
            since = tick
            distance = currentDistance
            return false
        }
        if (tick - since < Activities.STANDOFF_TICKS || currentDistance <= Threats.MELEE) return false
        opponent = null
        ignored[enemy.scoreboardName] = tick + Activities.IGNORE_TICKS
        activities.agent.decide("Leave ${enemy.scoreboardName}", 1.0, "no hit and no closer in 5 s")
        return true
    }
}
