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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.prediction.Place
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * The point an arrow that flies level to the south hits most likely through.
 */
class HitMapTest {

    private companion object {
        val SOUTH = Vec3(0.0, 0.0, 1.0)
    }

    private fun place(weight: Double, x: Double, z: Double = 20.0) =
        Place(weight, feet = Vec3(x, 0.0, z), deviation = Vec3(0.3, 0.3, 0.3))

    private fun hitMap(vararg places: Place, height: Double = 1.8) =
        HitMap(SOUTH, places.asList(), height, halfWidth = 0.3, margin = 0.1, spread = 0.0)

    @Test
    fun `the best point is in the middle of the likeliest place`() {
        val best = assertNotNull(hitMap(place(0.6, x = 0.0), place(0.4, x = 6.0, z = 30.0)).bestPoint())
        assertEquals(0.0, best.distanceTo(Vec3(0.0, 0.9, 20.0)), 0.1, "$best")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `places that overlap are likelier than a lone one that is likelier by itself`() {
        val best = assertNotNull(hitMap(place(0.4, x = 6.0), place(0.3, x = 0.0), place(0.3, x = 0.3)).bestPoint())
        assertEquals(0.15, best.x, 0.03)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `an arrow over the head misses`() {
        for (height in listOf(1.8, 0.6)) {
            val hitMap = hitMap(place(1.0, x = 0.0), height = height)
            val best = assertNotNull(hitMap.bestPoint())
            assertTrue(hitMap.hitChance(best) > 0.5)
            assertTrue(hitMap.hitChance(best.add(0.0, 1.0 + height / 2.0, 0.0)) < 0.1)
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `x and z that go together spread along their diagonal`() {
        val place = Place(1.0, Vec3.ZERO, deviation = Vec3(0.5, 0.5, 0.5), correlation = 0.8)
        val along = place.varianceAlong(Vec3(1.0, 0.0, 1.0).normalize())
        assertTrue(along > 2 * place.varianceAlong(Vec3(1.0, 0.0, -1.0).normalize()))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `no places or zero total weight yield no point and no NaN`() {
        for (empty in listOf(hitMap(), hitMap(place(0.0, x = 0.0)))) {
            assertNull(empty.bestPoint())
            assertEquals(0.0, empty.hitChance(Vec3(0.0, 0.9, 20.0)))
            assertEquals(0.0, empty.visibleShare { true })
            assertTrue(empty.likeliest(2).isEmpty())
        }
    }
}
