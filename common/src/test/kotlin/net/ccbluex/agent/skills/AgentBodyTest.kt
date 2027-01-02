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

package net.ccbluex.agent.skills

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.entity.launchMovement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * What a body that moves says about what it is about to shoot.
 */
class AgentBodyTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val handle = TestLevel(TestWorld.flat()).player(TestWorld.feet(0, 1, 0))
    private val body = TestAgentBody(handle)

    @Test
    fun `the eyes go on as in the last tick`() {
        handle.setOldPosAndRot()
        handle.setPos(handle.position().add(0.2, 0.1, -0.1))
        val eye = body.player.eyePosition
        assertEquals(0.0, body.eyePositionInTicks(3).distanceTo(eye.add(0.6, 0.3, -0.3)), 1.0E-9)
        assertEquals(eye, body.eyePositionInTicks(0))
    }

    @Test
    fun `an arrow gets the movement of its shooter, but no fall from one on the ground`() {
        handle.setDeltaMovement(0.2, -0.08, 0.1)
        handle.setOnGround(true)
        assertEquals(Vec3(0.2, 0.0, 0.1), body.player.launchMovement())
        handle.setOnGround(false)
        assertEquals(Vec3(0.2, -0.08, 0.1), body.player.launchMovement())
    }
}
