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

package net.ccbluex.agent.navigation

import org.junit.jupiter.api.Test
import java.util.Random
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * A look along a straight way strays a little from it, softly, and never settles on the exact way.
 *
 * @agent claude-opus-5-5
 */
internal class GazeTest {

    @Test
    fun `the look strays within a few degrees, softly, and never rests on the way walked`() {
        for (seed in 0L until 20L) {
            val gaze = Gaze(Random(seed))
            var onTheWay = 0
            var yRot = 0f
            var xRot = 0f
            repeat(6000) {
                gaze.tick()
                assertTrue(abs(gaze.yRot) <= Gaze.MAX_Y_ROT && abs(gaze.xRot) <= Gaze.MAX_X_ROT, "Strays too far")
                assertTrue(abs(gaze.yRot - yRot) < 0.5f && abs(gaze.xRot - xRot) < 0.5f, "Jumps instead of easing")
                yRot = gaze.yRot
                xRot = gaze.xRot
                onTheWay = if (abs(gaze.yRot) < 0.05f) onTheWay + 1 else 0
                assertTrue(onTheWay < 10, "Rests on the way walked for $onTheWay ticks with seed $seed")
            }
        }
    }
}
