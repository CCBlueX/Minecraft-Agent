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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The axes hits are measured along.
 *
 * From LiquidBounce: [AutoBowAiBallisticsTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallisticsTest.kt#L46-L56)
 */
class ImpactPlaneTest {

    @Test
    fun `the axes are unit vectors square to the arrow`() {
        for (direction in listOf(Vec3(0.4, 0.3, 0.866), Vec3(-0.7, -0.4, 0.2), Vec3(0.0, -1.0, 0.0))) {
            val plane = ImpactPlane(direction.normalize())
            assertEquals(1.0, plane.across.length(), 1.0E-9)
            assertEquals(1.0, plane.up.length(), 1.0E-9)
            assertEquals(0.0, plane.across.y)
            assertEquals(0.0, plane.across.dot(plane.direction), 1.0E-9)
            assertEquals(0.0, plane.up.dot(plane.direction), 1.0E-9)
            assertEquals(0.0, plane.up.dot(plane.across), 1.0E-9)
        }
    }

    @Test
    fun `across leads to the right and up is up`() {
        val north = ImpactPlane(Vec3(0.0, 0.0, -1.0))
        assertTrue(north.across.x > 0.0)
        assertTrue(north.up.y > 0.0)
    }
}
