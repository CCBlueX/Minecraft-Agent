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
import net.ccbluex.agent.world.entity.LivingEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * How fast a player rises or falls by the last positions the server sent.
 */
class VelocityTest {

    private fun sample(tick: Int, height: Double) = Sample(
        tick = tick,
        pos = Vec3(0.28 * tick, height, 0.0),
        yRot = -90f,
        xRot = 0f,
        flags = if (height > 0.0) 0 else Sample.ON_GROUND,
    )

    private fun velocity(vararg heights: Pair<Int, Double>): Double {
        val samples = heights.map { (tick, height) -> sample(tick, height) }
        return Velocity.of(samples, samples.last()).y
    }

    @Test
    fun `a jump and a fall are known however late their packets come`() {
        val heights = arrayListOf(0.0)
        val speeds = arrayListOf(LivingEntity.BASE_JUMP_POWER.toDouble())
        repeat(12) {
            heights += heights.last() + speeds.last()
            speeds += Velocity.fall(speeds.last())
        }
        for (gap in 1..3) {
            assertEquals(speeds[gap], velocity(8 to 0.0, 9 to 0.0, 9 + gap to heights[gap]), 1.0E-6)
            val falling = velocity(8 to heights[8], 9 to heights[9], 9 + gap to heights[9 + gap])
            assertEquals(speeds[9 + gap], falling, 1.0E-6)
        }
    }
}
