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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Out of wool on the far side of a gap, the agent walked between the middle, 71 blocks from its spawn, and the end of
 * its bridge, 31 blocks from it, for two and a half minutes on its way home.
 *
 * @agent claude-opus-5-5
 */
class WayHomeTest {

    private fun lostTick(ticks: Int, distance: (Int) -> Double): Int? {
        val way = WayHome()
        return (0..ticks).firstOrNull {
            way.heading(it.toLong(), distance(it))
            way.isLost(it.toLong())
        }
    }

    @Test
    fun `back and forth without getting closer is lost`() {
        val walk = { tick: Int -> tick % 300 / 7.5 }
        val lost = lostTick(3000) { if (it / 300 % 2 == 0) 31.0 + walk(it) else 71.0 - walk(it) }
        assertEquals(WayHome.LOST_TICKS.toInt() + 1, lost)
    }

    @Test
    fun `a long way that comes closer is not`() {
        assertNull(lostTick(3000) { 140.0 - it / 25.0 })
    }

    @Test
    fun `a trip home after a break starts anew`() {
        val way = WayHome()
        way.heading(0, 40.0)
        way.heading(1000, 40.0)
        assertEquals(false, way.isLost(1000))
        assertEquals(false, way.isLost(1200))
    }
}
