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
package net.ccbluex.agent.pathfinder.run

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.SplittableRandom
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
internal class BendTest {

    @ParameterizedTest
    @ValueSource(ints = [2, 7, 10, 25])
    fun `a curve is bent until the flight is as short as asked for`(air: Int) {
        val push = 1.5
        val straight = push + Bend.way(Curve(0f, 0f), air).z
        val random = SplittableRandom(1)
        val flights = List(100) { Bend.random(air, random).flight(straight * 0.99, push, gain = 1.0) }.filterNotNull()
        assertTrue(flights.isNotEmpty())
        for (flight in flights) {
            assertEquals(straight * 0.99, flight.way.horizontalDistance(), 0.01)
            assertEquals(0.0, Bend.way(flight.curve, air).add(0.0, 0.0, push).distanceTo(flight.way), 0.01)
        }
    }
}
