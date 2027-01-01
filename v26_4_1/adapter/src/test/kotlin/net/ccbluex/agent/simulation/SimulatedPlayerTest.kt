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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Tests for [SimulatedPlayer] collision and sprint handling.
 *
 * @agent gemini-4-neon
 */
class SimulatedPlayerTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `minor horizontal collision stays true while grazing and near parallel to a wall`() {
        val world = TestWorld.flat().fill(1, 1, -2, 1, 2, 10)
        val level = TestLevel(world)
        val input = SimulatedInput(
            Input(
                forward = true,
                backward = false,
                left = false,
                right = false,
                jump = false,
                shift = false,
                sprint = true,
            ),
        )

        for (yRot in listOf(-3f, -0.05f)) {
            val source = level.player(Vec3(0.7, 1.0, 0.5).toAgent(), yRot).apply {
                deltaMovement = Vec3(0.0, -0.0784000015258789, 0.0)
                isSprinting = true
            }
            val simulated = SimulatedPlayer.fromPlayer(source, input, continuesTick = false)
            repeat(2) { simulated.tick() }

            assertTrue(simulated.horizontalCollision, "Expected horizontal collision at yRot $yRot")
            assertTrue(simulated.minorHorizontalCollision, "Expected minor horizontal collision at yRot $yRot")
            assertTrue(simulated.isSprinting, "Expected sprinting to continue on minor collision at yRot $yRot")
        }
    }
}
