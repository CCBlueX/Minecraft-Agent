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

/**
 * Melee with one enemy: it starts within [Threats.MELEE] of an enemy it can walk to, and holds for [HOLD_TICKS] after
 * the enemy was last that close while it stays within [HOLD], since every knockback throws the enemy out of melee and
 * often over a gap. Let go at once, the fighter stopped hitting and walked off to its plan between two hits.
 *
 * @agent claude-opus-5-5
 */
internal class Melee {

    private var enemy = -1
    private var closeAt = Long.MIN_VALUE

    /**
     * Whether [enemy], [distance] away and [height] above or below at tick [now], is in melee.
     */
    fun isIn(enemy: Int, now: Long, distance: Double, height: Double, reachable: () -> Boolean): Boolean =
        isClose(distance, height) && reachable() ||
            enemy == this.enemy && now - closeAt <= HOLD_TICKS && distance <= HOLD && height < HOLD_HEIGHT

    /**
     * [enemy] is fought at tick [now]; a melee it is close in starts or goes on.
     */
    fun fought(enemy: Int, now: Long, distance: Double, height: Double, reachable: () -> Boolean) {
        if (isClose(distance, height) && reachable()) {
            this.enemy = enemy
            closeAt = now
        }
    }

    private fun isClose(distance: Double, height: Double) = distance <= Threats.MELEE && height < Threats.CLOSE_HEIGHT

    companion object {
        const val HOLD = 8.0
        const val HOLD_HEIGHT = 5.0
        const val HOLD_TICKS = 40
    }
}
