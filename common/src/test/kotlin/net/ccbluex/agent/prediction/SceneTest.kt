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
import net.ccbluex.agent.v26_4_1.toAgent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a runner is taken for, and how likely that makes each way to go on.
 */
class SceneTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val BRIDGE = TestWorld().fill(-20, -1, 0, 20, -1, 0)
    }

    private val opponent = OtherPlayer(Vec3(3.5, 0.0, 0.5), distance = 3.0, velocity = Vec3.ZERO)

    private fun scene(world: TestWorld = ground(), configure: Movement.() -> Unit = {}): Scene {
        val kinematics = Movement.runner().apply(configure).kinematics()
        val gait = Gait.of(kinematics, eye = Vec3(0.5, 1.62, -20.0))
        return Scene.of(kinematics, gait, Ground(TestLevel(world).toAgent(), null))
    }

    /**
     * How likely it goes on as expected, slows down and keeps its speed.
     */
    private fun Scene.groundWeights() = Mode.of(this, trust = null).take(Mode.GROUND_MODES).map { it.weight }

    @Test
    fun `who runs straight along a bridge keeps its speed`() {
        val scene = scene(BRIDGE)
        assertTrue(scene.isOnBridge && scene.isSteadyRunner)
        assertFalse(scene.isOnIsland)
        val (_, slowing, keeping) = scene.groundWeights()
        assertTrue(keeping > 2 * slowing)
    }

    @Test
    fun `who stays around one spot slows down`() {
        val scene = scene { confinement = 1.5 }
        assertTrue(scene.isOnIsland && scene.isConfined)
        assertFalse(scene.isOnBridge || scene.isSteadyRunner)
        val (_, slowing, keeping) = scene.groundWeights()
        assertTrue(slowing > keeping)
    }

    @Test
    fun `who jumped before jumps again, unless it eats or sneaks`() {
        fun hopWeight(flags: Int) = scene {
            jumps = 2
            this.flags = Sample.ON_GROUND or flags
        }.hopWeight
        assertTrue(hopWeight(Sample.SPRINTING) > 0.5)
        assertEquals(0.0, hopWeight(Sample.USING_ITEM))
        assertEquals(0.0, hopWeight(Sample.SNEAKING))
    }

    @Test
    fun `who fights jumps now or a little later`() {
        val modes = Mode.of(scene { nearestOther = opponent }, trust = null)
        assertEquals(listOf(0, 4), modes.drop(Mode.GROUND_MODES).map { it.hopDelay })
        assertEquals(1.0, modes.sumOf { it.weight }, 1.0E-9)
    }

    @Test
    fun `who places blocks behind itself builds a bridge`() {
        fun gait(configure: Movement.() -> Unit) = scene(BRIDGE) {
            velocity = Velocity(0.15, 0.0, 0.0)
            averageVelocity = Vec3(0.05, 0.0, 0.0)
            yRot = 90f
            configure()
        }.gait
        assertFalse(gait { }.isBridging)
        assertTrue(gait { isBuilding = true }.isBridging)
        val lookingDown = gait { xRot = 75f }
        assertTrue(lookingDown.isBridging)
        assertEquals(0.095, lookingDown.speed, 1.0E-9)
    }
}
