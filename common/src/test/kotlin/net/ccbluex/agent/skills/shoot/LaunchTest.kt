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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.SimulatedArrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.floor
import kotlin.test.assertNotNull

/**
 * Flights found for arrows, against [SimulatedArrow] flown tick by tick, and what counts as a free way.
 */
class LaunchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    /**
     * Where an arrow shot along [rotation] is after [ticks], between two ticks on the straight line.
     */
    private fun fly(launch: Launch, rotation: ViewRotation, ticks: Double, movement: Vec3 = Vec3.ZERO): Vec3 {
        val velocity = Vec3.directionFromRotation(rotation.xRot, rotation.yRot).scale(launch.speed)
        val arrow = SimulatedArrow(TestWorld(), null, launch.source, velocity.add(movement))
        repeat(floor(ticks).toInt()) { arrow.tick() }
        return arrow.pos.add(arrow.deltaMovement.scale(ticks - floor(ticks)))
    }

    @Test
    fun `an arrow is where its flight ends`() {
        val points = listOf(Vec3(3.0, 1.5, 9.0), Vec3(-12.0, 7.0, 20.0), Vec3(25.0, -4.0, -31.0))
        val shots = listOf(3.0 to Vec3.ZERO, 3.0 to Vec3(0.2, 0.0, -0.1), 2.1 to Vec3(-0.1, 0.3, 0.1))
        for ((speed, movement) in shots) {
            val launch = launch(speed = speed, movement = movement)
            for (point in points) {
                val flight = assertNotNull(launch.flightTo { point }, "no flight to $point")
                val end = fly(launch, flight.rotation, flight.ticks, movement)
                assertTrue(end.distanceTo(point) < 0.03, "aimed at $point, got to $end")
                assertTrue(launch.arrivalOf(flight).distanceTo(point) < 0.03)
            }
        }
    }

    @Test
    fun `a moving point is met where it is by then`() {
        val launch = launch()
        val pointAt = { ticks: Double -> Vec3(-5.0 + 0.28 * ticks, 1.9, 30.0) }
        val flight = assertNotNull(launch.flightTo { pointAt(it) })
        val end = fly(launch, flight.rotation, flight.ticks)
        assertTrue(end.distanceTo(pointAt(flight.ticks)) < 0.03, "got to $end")
    }

    @Test
    fun `what a weak bow does not reach has no flight`() {
        assertNotNull(launch(speed = 3.0).flightTo { Vec3(0.5, 2.0, 60.0) })
        assertNull(launch(speed = 0.8).flightTo { Vec3(0.5, 2.0, 60.0) })
    }

    @Test
    fun `arrows spread more the longer they fly`() {
        val launch = launch()
        val (soon, later, last) = listOf(4.0, 12.0, 25.0).map(launch::spreadAt)
        assertTrue(soon > 0.0)
        assertTrue(later > soon)
        assertTrue(last > later)
    }

    @Test
    fun `a flight is clear when the arrow fits, wide when it may spread`() {
        val point = Vec3(0.5, 2.5, 20.5)
        fun clearance(world: TestWorld): Double {
            val launch = launch(world)
            return launch.clearance(assertNotNull(launch.flightTo { point }), below = 0.12)
        }
        val wall = TestWorld.flat().fill(-3, 1, 10, 3, 6, 10)
        val gap = TestWorld.flat().fill(-3, 1, 10, 3, 6, 10).set(0, 2, 10, TestWorld.AIR)
        assertEquals(1.0, clearance(TestWorld.flat()), 1.0E-9)
        assertEquals(0.0, clearance(wall))
        assertTrue(clearance(gap) > 0.0, "the arrow fits through")
    }

    @Test
    fun `a gap wide enough close by is not so far away, nor at its edge`() {
        fun clearance(z: Int, x: Double = 0.08, y: Double = 2.5): Double {
            val launch = launch(TestWorld.flat().fill(-3, 1, z, 3, 6, z).set(0, 2, z, TestWorld.AIR))
            return launch.clearance(assertNotNull(launch.flightTo { Vec3(x, y, z + 0.5) }), below = 0.12)
        }
        assertEquals(1.0, clearance(z = 8), 1.0E-9)
        assertEquals(0.84, clearance(z = 26), 1.0E-9)
        assertEquals(0.84, clearance(z = 8, x = 0.5, y = 2.1), 1.0E-9)
    }
}
