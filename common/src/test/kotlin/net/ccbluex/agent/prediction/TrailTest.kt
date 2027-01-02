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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.PlayerMotion.Companion.PLAIN_FRICTION
import net.ccbluex.agent.v26_4_1.toAgent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * What the last ticks of a player say about the way it moves.
 *
 * @agent claude-opus-5-6
 */
class TrailTest {

    private companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val runner = TestLevel(TestWorld.flat()).player(TestWorld.feet(0, 1, 0)).toAgent()

    private fun trail(ticks: Int, pos: (Int) -> Vec3) = Trail().apply {
        for (tick in 0 until ticks) {
            val sample = Sample(
                tick = tick,
                pos = pos(tick),
                yRot = 0f,
                xRot = 0f,
                flags = Sample.ON_GROUND,
                friction = PLAIN_FRICTION,
                updateInterval = 2,
            )
            add(runner, sample)
        }
    }

    @Test
    fun `who runs to and fro gets nowhere`() {
        assertEquals(0.28, trail(ticks = 40) { Vec3(0.28 * it, 0.0, 0.0) }.average.x, 1.0E-9)
        assertTrue(trail(ticks = 40) { Vec3(0.28 * abs(it % 20 - 10), 0.0, 0.0) }.average.length() < 0.03)
    }

    @Test
    fun `jumps of the last two seconds count`() {
        fun hopping(since: Int) = trail(ticks = 45) { Vec3(0.0, if (it >= since && it % 10 < 5) 0.5 else 0.0, 0.0) }
        assertEquals(0, hopping(since = 45).jumps)
        assertEquals(2, hopping(since = 25).jumps)
        assertEquals(4, hopping(since = 0).jumps)
    }

    @Test
    fun `who climbs rose lately`() {
        assertEquals(0.4, trail(ticks = 12) { Vec3(0.0, 0.1 * it, 0.0) }.recentRise, 1.0E-9)
    }
}
