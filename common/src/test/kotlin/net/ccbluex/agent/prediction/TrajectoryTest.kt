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
import org.junit.jupiter.api.Test

/**
 * Where a predicted player is between two ticks.
 */
class TrajectoryTest {

    @Test
    fun `between two ticks it is between the two places`() {
        val trajectory = Trajectory.of { Vec3(it.toDouble(), it * it.toDouble(), -2.0 * it) }
        assertEquals(Vec3(3.0, 9.0, -6.0), trajectory.positionAt(3.0))
        assertEquals(Vec3(3.5, 12.5, -7.0), trajectory.positionAt(3.5))
    }
}
