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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * Landing from a parkour jump, the walk let go of sprint for one tick and the host started it again before the
 * next measure: the move made walking was taken for a slow sprint, and the next jump was given up as too far.
 *
 * @agent claude-opus-5-5
 */
internal class StrideTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `a move across a change of speed is not measured`() {
        assertEquals(1.0, factorAfter(push = 0.1, isSprinting = true, pressedSprint = true))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a sprint the server ended after the move is not measured`() {
        assertEquals(1.0, factorAfter(push = 0.13, isSprinting = false, pressedSprint = true))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a faster walk is measured`() {
        assertEquals(1.15, factorAfter(push = 0.13, isSprinting = false, pressedSprint = false), 1.0E-6)
    }

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    private fun factorAfter(push: Double, isSprinting: Boolean, pressedSprint: Boolean): Double {
        val player = TestLevel(TestWorld.flat()).player(Vec3(0.5, 1.0, 0.5))
        val stride = Stride()
        player.setOnGround(true)
        player.deltaMovement = McVec3(0.2, 0.0, 0.0)
        player.tickCount = 1
        stride.tick(player.toAgent(), pressedSprint = false)

        player.setPos(player.x + 0.2 + push * 0.98, player.y, player.z)
        player.isSprinting = isSprinting
        player.tickCount = 2
        stride.tick(player.toAgent(), pressedSprint)
        return stride.factor
    }

    @Test
    fun `a teleport does not inflate stride factor`() {
        val player = TestLevel(TestWorld.flat()).player(Vec3(0.5, 1.0, 0.5))
        val stride = Stride()
        player.setOnGround(true)
        player.deltaMovement = McVec3(0.0, -0.0784, 0.0)
        player.tickCount = 1
        stride.tick(player.toAgent(), pressedSprint = false)

        player.setPos(40.5, 1.0, 0.5)
        player.tickCount = 2
        stride.tick(player.toAgent(), pressedSprint = false)

        assertEquals(1.0, stride.factor)
    }

    @Test
    fun `knockback does not change stride factor`() {
        val player = TestLevel(TestWorld.flat()).player(Vec3(0.5, 1.0, 0.5))
        val stride = Stride()
        player.setOnGround(true)
        player.deltaMovement = McVec3(0.0, -0.0784, 0.0)
        player.tickCount = 1
        stride.tick(player.toAgent(), pressedSprint = false)

        player.setPos(0.85, 1.0, 0.5)
        player.hurtTime = 9
        player.tickCount = 2
        stride.tick(player.toAgent(), pressedSprint = false)

        assertEquals(1.0, stride.factor)
    }
}
