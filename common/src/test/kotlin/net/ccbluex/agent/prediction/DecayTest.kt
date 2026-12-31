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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How long a player keeps the velocity it has.
 */
class DecayTest {

    private val opponent = OtherPlayer(Vec3(3.5, 0.0, 0.5), distance = 3.0, velocity = Vec3.ZERO)

    private fun decay(configure: Movement.() -> Unit = {}): Decay {
        val kinematics = Movement.runner().apply { straightness = 0.9 }.apply(configure).kinematics()
        return Decay.of(kinematics, Gait.of(kinematics, eye = Vec3(0.5, 1.62, -20.0)))
    }

    @Test
    fun `who runs on keeps its velocity, who does something else loses it sooner`() {
        val running = decay().perTick
        assertTrue(decay { straightness = 1.0 }.perTick > running)
        val others = mapOf<String, Movement.() -> Unit>(
            "sneaks" to { flags = Sample.ON_GROUND or Sample.SNEAKING },
            "eats" to { flags = Sample.ON_GROUND or Sample.USING_ITEM },
            "swims" to { flags = Sample.SLOWED },
            "turns" to { recentTurn = 60.0 },
            "turned back" to { reversals = 1 },
            "fights" to { nearestOther = opponent },
            "gets slower" to { velocity = Velocity(0.28, 0.0, 0.0, speedRatio = 0.5) },
            "goes sideways" to { yRot = 0f },
        )
        for ((what, configure) in others) {
            val kept = decay(configure).perTick
            assertTrue(kept < running - 0.01, "who $what keeps $kept a tick, not less than $running")
        }
    }

    @Test
    fun `who dodges keeps little of it for long`() {
        val dodging = decay {
            reversals = 2
            straightness = 0.6
        }
        assertTrue(dodging.slowShare < 0.45)
        assertTrue(decay { straightness = 1.0 }.slowShare > 0.9)
    }

    @Test
    fun `what lasts is evened out over the last ticks, but not in a fight`() {
        val average = Vec3(0.18, 0.0, 0.05)
        val velocity = decay { averageVelocity = average }.velocity
        assertEquals(0.252, velocity.x, 1.0E-9)
        assertEquals(0.014, velocity.z, 1.0E-9)
        val fighting = decay {
            averageVelocity = average
            nearestOther = opponent
        }
        assertEquals(Vec3(0.28, 0.0, 0.0), fighting.velocity)
    }
}
