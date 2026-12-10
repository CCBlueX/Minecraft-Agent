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

package net.ccbluex.agent.skills.gather

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Exploring walks on the way it went, so a long search ends up far from where it began.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class ExploringTest {

    @Test
    fun `walks of 40 blocks on the way kept end far off, not round the start`() {
        val random = Random(3)
        var kept = Double.NaN
        var x = 0.0
        var z = 0.0
        repeat(20) {
            kept = wayToExplore(kept, 0, random)
            x += cos(kept) * 40
            z += sin(kept) * 40
        }
        val distance = hypot(x, z)
        assertTrue(distance > 400, "Got only ${distance.toInt()} blocks from the start in 800 blocks walked")
    }

    @Test
    fun `each try that led nowhere turns further aside`() {
        val random = Random(7)
        fun spread(attempt: Int) = (1..500).map { abs(wayToExplore(0.0, attempt, random)) }.average()
        assertTrue(spread(0) < 0.4 && spread(3) > 1.0, "Spread ${spread(0)} at first, ${spread(3)} after three tries")
        assertTrue((1..500).map { wayToExplore(Double.NaN, 0, random) }.any { it > PI }, "No kept way goes anywhere")
    }
}
