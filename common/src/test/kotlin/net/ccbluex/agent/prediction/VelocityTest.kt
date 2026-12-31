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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How fast a player moves by the last positions the server sent.
 */
class VelocityTest {

    private fun sample(tick: Int, x: Double = 0.28 * tick, height: Double = 0.0) = Sample(
        tick = tick,
        pos = Vec3(x, height, 0.0),
        yRot = -90f,
        xRot = 0f,
        flags = if (height > 0.0) 0 else Sample.ON_GROUND,
    )

    /**
     * The velocity [staleTicks] after the last of [changes].
     */
    private fun velocity(vararg changes: Sample, staleTicks: Int = 0): Velocity {
        val last = changes.last()
        return Velocity.of(changes.asList(), sample(last.tick + staleTicks, last.pos.x, last.pos.y))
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
            val jumping = velocity(sample(8), sample(9), sample(9 + gap, height = heights[gap]))
            assertEquals(speeds[gap], jumping.y, 1.0E-6)
            val falling = velocity(
                sample(8, height = heights[8]),
                sample(9, height = heights[9]),
                sample(9 + gap, height = heights[9 + gap]),
            )
            assertEquals(speeds[9 + gap], falling.y, 1.0E-6)
        }
    }

    @Test
    fun `who runs down a small step does not fall`() {
        assertEquals(0.0, velocity(sample(8, height = 0.03), sample(9)).y)
        assertTrue(velocity(sample(8, height = 0.53), sample(9, height = 0.5)).y < -0.05)
    }

    @Test
    fun `a velocity is evened out with the one before, unless it turned`() {
        val faster = velocity(sample(7, x = 0.0), sample(8, x = 0.2), sample(9, x = 0.5))
        assertEquals(0.272, faster.x, 1.0E-9)
        assertEquals(1.5, faster.speedRatio, 1.0E-9)
        assertEquals(-0.3, velocity(sample(7, x = 0.0), sample(8, x = 0.2), sample(9, x = -0.1)).x, 1.0E-9)
    }

    @Test
    fun `the longer nothing is heard the less is left`() {
        for ((staleTicks, kept) in listOf(1.0, 1.0, 0.55, 0.18, 0.0).withIndex()) {
            val velocity = velocity(sample(7), sample(8), sample(9), staleTicks = staleTicks)
            assertEquals(0.28 * kept, velocity.x, 1.0E-9, "$staleTicks ticks later")
        }
    }
}
