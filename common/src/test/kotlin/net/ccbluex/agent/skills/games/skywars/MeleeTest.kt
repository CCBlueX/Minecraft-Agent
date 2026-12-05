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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A last fight on the middle island: the agent let go of its enemy and took it up again nine times in thirteen
 * seconds, and between two hits walked towards an island it meant to raid. Every hit throws the enemy out of melee or
 * over a gap, which ended the fight at once.
 *
 * @agent claude-opus-5-5
 */
class MeleeTest {

    private val enemy = 7
    private val other = 8

    @Test
    fun holdsAnEnemyKnockedOutOfMelee() {
        val melee = Melee()
        val reachable = { true }
        val overGap = { false }
        assertEquals(true, melee.isIn(enemy, 0, 2.5, 0.0, reachable))
        melee.fought(enemy, 0, 2.5, 0.0, reachable)
        assertEquals(true, melee.isIn(enemy, 5, 6.0, 1.2, overGap))
        assertEquals(true, melee.isIn(enemy, 10, 7.5, 0.4, overGap))
        assertEquals(false, melee.isIn(enemy, 10, 9.0, 0.0, reachable))
        assertEquals(false, melee.isIn(other, 10, 6.0, 0.0, reachable))
        assertEquals(false, melee.isIn(enemy, 10, 4.0, 6.0, reachable))
    }

    @Test
    fun letsGoOfAnEnemyThatStaysAway() {
        val melee = Melee()
        melee.fought(enemy, 0, 3.0, 0.0) { true }
        melee.fought(enemy, 20, 6.0, 0.0) { true }
        assertEquals(true, melee.isIn(enemy, Melee.HOLD_TICKS.toLong(), 6.0, 0.0) { false })
        assertEquals(false, melee.isIn(enemy, Melee.HOLD_TICKS + 1L, 6.0, 0.0) { false })
    }

    @Test
    fun startsOnlyWithAnEnemyItCanWalkTo() {
        val melee = Melee()
        melee.fought(enemy, 0, 3.0, 0.0) { false }
        assertEquals(false, melee.isIn(enemy, 5, 3.0, 0.0) { false })
        assertEquals(false, melee.isIn(enemy, 5, 6.0, 0.0) { true })
    }
}
