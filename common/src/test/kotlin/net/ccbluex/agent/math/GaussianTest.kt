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

package net.ccbluex.agent.math

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The share of a normal distribution within a box, and how it changes with the place of the box.
 *
 * From LiquidBounce: [AutoBowAiBallisticsTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallisticsTest.kt#L33-L44)
 */
class GaussianTest {

    private val halfExtent = 0.3
    private val sigma = 0.3

    @Test
    fun `the share is largest in the middle and the same to both sides`() {
        val middle = gaussianShare(0.0, halfExtent, sigma)
        assertEquals(0.682689, middle, 1.0E-4)
        assertEquals(gaussianShare(-0.25, halfExtent, sigma), gaussianShare(0.25, halfExtent, sigma), 1.0E-9)
        assertTrue(gaussianShare(0.25, halfExtent, sigma) < middle)
        assertTrue(gaussianShare(2.0, halfExtent, sigma) < 1.0E-5)
    }

    @Test
    fun `the slope is how the share changes, the bend how the slope does`() {
        val step = 1.0E-2
        for (delta in listOf(-0.7, -0.1, 0.0, 0.2, 0.5)) {
            val shares = listOf(delta - step, delta + step).map { gaussianShare(it, halfExtent, sigma) }
            val slopes = listOf(delta - step, delta + step).map { gaussianSlope(it, halfExtent, sigma) }
            assertEquals((shares[1] - shares[0]) / (2 * step), gaussianSlope(delta, halfExtent, sigma), 5.0E-3)
            assertEquals((slopes[0] - slopes[1]) / (2 * step), gaussianBend(delta, halfExtent, sigma), 5.0E-2)
        }
    }
}
