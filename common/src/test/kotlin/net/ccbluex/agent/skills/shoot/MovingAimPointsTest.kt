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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.Sample
import net.ccbluex.agent.prediction.Velocity
import net.ccbluex.agent.prediction.ground
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Where who runs to the east is aimed at some ticks later, by the blocks in its way and by what else it does.
 */
class MovingAimPointsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun points(world: TestWorld = ground(), configure: Movement.() -> Unit = {}): AimPoints =
        Movement.runner().apply(configure).aimPoints(world, eye = Vec3(0.5, 1.62, -20.0))

    @Test
    fun `a block is jumped on, by who walks slowly too`() {
        for ((x, speed) in listOf(0.5 to 0.28, 1.2 to 0.1)) {
            val later = points(ground().fill(2, 0, -5, 12, 0, 5)) {
                pos = Vec3(x, 0.0, 0.5)
                velocity = Velocity(speed, 0.0, 0.0)
            }.positionAt(12.0)
            assertTrue(later.y > 0.8, "gets to $later")
        }
    }

    @Test
    fun `a wall makes it turn aside`() {
        val later = points(ground().fill(3, 0, -10, 3, 1, 10)) { yRot = -70f }.positionAt(22.0)
        assertTrue(later.z > 1.8, "gets to $later")
    }

    @Test
    fun `an edge two blocks high is run off`() {
        val later = points(TestWorld().fill(-20, -1, -20, 2, -1, 20).fill(3, -3, -20, 20, -3, 20)).positionAt(22.0)
        assertTrue(later.y < -1.5, "gets to $later")
    }

    @Test
    fun `who gets to an edge goes on along it`() {
        val later = points(TestWorld().fill(-20, -1, 0, 20, -1, 20)) {
            pos = Vec3(0.5, 0.0, -0.2)
            velocity = Velocity(0.14, 0.0, -0.1)
        }.positionAt(22.0)
        assertTrue(later.x > 2.5, "gets to $later")
        assertEquals(0.0, later.y, 0.2)
    }

    @Test
    fun `a gap is leapt over at a run`() {
        val islands = TestWorld().fill(-10, -1, -5, 0, -1, 5).fill(4, -1, -5, 14, -1, 5)
        val later = points(islands) { pos = Vec3(1.2, 0.0, 0.5) }.positionAt(14.0)
        assertTrue(later.x > 3.7, "gets to $later")
        assertTrue(later.y > -0.5, "gets to $later")
    }

    @Test
    fun `the middle of a bridge one wide is kept to`() {
        val points = points(TestWorld().fill(-8, -1, 0, 20, -1, 0)) { pos = Vec3(0.5, 0.0, 0.68) }
        assertEquals(0.5, points.positionAt(10.0).z, 0.05)
    }

    @Test
    fun `who falls next to an island falls on`() {
        val later = points(TestWorld().fill(-3, -1, -3, 1, -1, 3)) {
            pos = Vec3(2.6, -0.45, 0.5)
            velocity = Velocity(0.1, -0.4, 0.0)
            flags = 0
            airShare = 0.3
        }.positionAt(12.0)
        assertTrue(later.y < -8.0, "gets to $later")
    }

    @Test
    fun `who jumps beside an island gets back onto it`() {
        val points = points(TestWorld().fill(-3, -1, -3, 1, -1, 3)) {
            pos = Vec3(2.4, 0.3, 0.5)
            velocity = Velocity(0.02, -0.1, 0.0)
            flags = 0
            airShare = 0.3
        }
        assertEquals(0.0, points.positionAt(8.0).y, 0.3)
    }

    @Test
    fun `who rose falls, though the server still says it is on the ground`() {
        val soon = points {
            pos = Vec3(0.5, 0.5, 0.5)
            recentRise = 0.4
        }.positionAt(1.0)
        assertTrue(soon.y > 0.3, "gets to $soon")
    }

    @Test
    fun `a ceiling ends a jump`() {
        val points = points(ground().fill(-20, 2, -20, 20, 2, 20)) {
            pos = Vec3(0.5, 0.1, 0.5)
            velocity = Velocity(0.28, 0.33, 0.0)
            flags = Sample.SPRINTING
            jumps = 2
            airShare = 0.4
        }
        assertTrue((0..12).all { points.positionAt(it.toDouble()).y < 0.35 })
    }

    @Test
    fun `who sprints and jumps gets further than who only runs`() {
        val running = points().positionAt(22.0)
        val jumping = points {
            jumps = 3
            airShare = 0.5
        }.positionAt(22.0)
        assertTrue(jumping.x > 0.5 + 22 * 0.28, "gets to $jumping")
        assertTrue(jumping.x > running.x + 0.5, "gets to $jumping, $running without")
    }

    @Test
    fun `who sinks in water is soon slow`() {
        val later = points {
            pos = Vec3(0.5, 5.0, 0.5)
            velocity = Velocity(0.1, -0.2, 0.0)
            flags = Sample.SLOWED
        }.positionAt(25.0)
        assertEquals(1.1, later.x, 0.1)
        assertEquals(3.8, later.y, 0.2)
    }

    @Test
    fun `who jumps against a wall slides along it`() {
        val later = points(ground().fill(2, 0, -20, 2, 4, 20)) {
            pos = Vec3(1.2, 0.42, 0.5)
            velocity = Velocity(0.2, 0.33, 0.2)
            yRot = -45f
            flags = Sample.SPRINTING
            airShare = 0.3
        }.positionAt(8.0)
        assertTrue(later.x < 1.75, "gets to $later")
        assertTrue(later.z > 1.5, "gets to $later")
    }

    @Test
    fun `an arrow from above hits the whole depth of a body`() {
        val points = Movement.runner().aimPoints(ground(), eye = Vec3(0.5, 40.0, 0.0))
        assertTrue(points.hitChanceAt(points.positionAt(6.0), 6.0) > 0.35)
    }

    @Test
    fun `who starts to run gets faster`() {
        val steady = points { velocity = Velocity(0.14, 0.0, 0.0) }.positionAt(10.0)
        val starting = points { velocity = Velocity(0.14, 0.0, 0.0, speedRatio = 1.8) }.positionAt(10.0)
        assertTrue(starting.x > steady.x + 0.5, "gets to $starting, not only to $steady")
    }

    @Test
    fun `who turns goes on turning that way`() {
        val right = points { turnRate = 8.0 }.positionAt(12.0)
        val left = points { turnRate = -8.0 }.positionAt(12.0)
        assertTrue(right.z > 0.65, "gets to $right")
        assertTrue(left.z < 0.35, "gets to $left")
    }

    @Test
    fun `who builds a bridge backwards goes on beyond its end`() {
        val later = points(TestWorld().fill(-8, -1, 0, 0, -1, 0)) {
            pos = Vec3(0.2, 0.0, 0.5)
            velocity = Velocity(0.15, 0.0, 0.0)
            yRot = 90f
            xRot = 75f
            flags = Sample.ON_GROUND
            isBuilding = true
        }.positionAt(15.0)
        assertTrue(later.x > 1.2, "gets to $later")
    }

    @Test
    fun `who builds a stair goes on rising`() {
        val later = points(TestWorld().fill(-8, -1, 0, 0, -1, 0)) {
            velocity = Velocity(0.1, 0.0, 0.0)
            averageVelocity = Vec3(0.1, 0.12, 0.0)
            yRot = 90f
            xRot = 70f
            flags = Sample.ON_GROUND
            isBuilding = true
        }.positionAt(10.0)
        assertTrue(later.y > 0.6, "gets to $later")
    }
}
