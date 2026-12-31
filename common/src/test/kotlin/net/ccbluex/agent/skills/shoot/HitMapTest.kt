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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The point an arrow that flies level hits most likely through.
 */
class HitMapTest {

    private val plane = ImpactPlane(Vec3(0.0, 0.0, 1.0))
    private val silhouette = Silhouette(halfWidth = 0.4, halfHeight = 0.9, deviationAcross = 0.3, deviationUp = 0.3)

    private fun place(weight: Double, across: Double, deep: Double) =
        HitMap.Place(weight = weight, across = across, up = 1.0, deep = deep, silhouette = silhouette)

    @Test
    fun `the best point is in the middle of the likeliest place`() {
        val start = plane.across.scale(0.4).add(plane.up.scale(0.7))
        val best = HitMap(plane, listOf(place(0.6, across = 0.0, deep = 20.0), place(0.4, across = 6.0, deep = 30.0)))
            .bestPoint(listOf(start))
        assertEquals(0.0, best.dot(plane.across), 0.03)
        assertEquals(1.0, best.dot(plane.up), 0.03)
        assertEquals(20.0, best.dot(plane.direction), 0.1)
    }

    @Test
    fun `an arrow goes between two places that overlap`() {
        val best = HitMap(plane, listOf(place(0.5, across = 0.0, deep = 20.0), place(0.5, across = 0.4, deep = 20.0)))
            .bestPoint(listOf(plane.up))
        assertEquals(0.2, best.dot(plane.across), 0.03)
    }
}
