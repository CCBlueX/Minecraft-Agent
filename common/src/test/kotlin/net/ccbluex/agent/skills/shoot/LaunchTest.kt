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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.world.Mechanics
import net.minecraft.world.entity.projectile.ProjectileUtil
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
    private fun fly(launch: Launch, rotation: ViewRotation, ticks: Double, speed: Double, movement: Vec3): Vec3 {
        val velocity = Vec3.directionFromRotation(rotation.xRot, rotation.yRot).scale(speed)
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
                val flight = assertNotNull(launch.flightTo(point), "no flight to $point")
                val end = fly(launch, flight.rotation, flight.ticks, speed, movement)
                assertTrue(end.distanceTo(point) < 0.03, "aimed at $point, got to $end")
                assertTrue(launch.arrivalOf(flight).distanceTo(point) < 0.03)
            }
        }
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `a flight ends where what moves is by then`() {
        val point = Vec3(3.0, 1.5, 12.0)
        val shots = Mechanics.entries.flatMap { listOf(Shot.pearl(it), Shot.hook(it)) } +
            listOfNotNull(Shot.bow(10), Shot.bow(20), Shot.windCharge())
        for (shot in shots) {
            for (motion in listOf(Vec3(0.28, 0.0, 0.0), Vec3(-0.2, 0.1, -0.2))) {
                val launch = launch(shot = shot, movement = Vec3(0.1, 0.0, 0.1))
                val flight = launch.flightTo(point, motion) ?: continue
                val target = point.add(motion.scale(flight.ticks))
                assertTrue(launch.arrivalOf(flight).distanceTo(target) < 0.03, "${shot.speed} missed $motion")
            }
        }
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `there is no flight to where drag stops a hook before`() {
        assertNull(launch(shot = Shot.hook(Mechanics.MODERN)).flightTo(Vec3(0.5, 2.0, 14.5)))
    }

    @Test
    fun `what a weak bow does not reach has no flight`() {
        assertNotNull(launch(speed = 3.0).flightTo(Vec3(0.5, 2.0, 60.0)))
        assertNull(launch(speed = 0.8).flightTo(Vec3(0.5, 2.0, 60.0)))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a shot without drag has a flight, and non-finite points never yield a rotation`() {
        val point = Vec3(3.0, 1.5, 18.0)
        val noDrag = launch(shot = Shot(speed = 3.0, drag = 1.0))
        val flight = assertNotNull(noDrag.flightTo(point))
        assertTrue(flight.rotation.yRot.isFinite() && flight.rotation.xRot.isFinite())
        assertTrue(noDrag.arrivalOf(flight).distanceTo(point) < 0.03)
        assertNull(launch().flightTo(Vec3(Double.NaN, 2.0, 10.0)))
        assertNull(launch(movement = Vec3(Double.NaN, 0.0, 0.0)).flightTo(point))
    }

    @Test
    fun `a flight is clear when the arrow fits, wide when it may spread`() {
        val point = Vec3(0.5, 2.5, 20.5)
        fun clearance(world: TestWorld): Double {
            val launch = launch(world)
            return launch.clearance(assertNotNull(launch.flightTo(point)), below = 0.12)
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
            return launch.clearance(assertNotNull(launch.flightTo(Vec3(x, y, z + 0.5))), below = 0.12)
        }
        assertEquals(1.0, clearance(z = 8), 1.0E-9)
        assertEquals(0.84, clearance(z = 26), 1.0E-9)
        assertEquals(0.84, clearance(z = 8, x = 0.5, y = 2.1), 1.0E-9)
    }

    @Test
    fun `an arrow starts below the eyes, on old versions at the right hand`() {
        val eye = Vec3(0.5, 2.5, 0.5)
        val expected = mapOf(Mechanics.MODERN to Vec3(0.5, 2.4, 0.5), Mechanics.V1_8 to Vec3(0.34, 2.4, 0.5))
        for ((mechanics, from) in expected) {
            val south = Vec3(0.0, -0.3, 1.0)
            assertEquals(0.0, Launch.sourceOf(eye, south, mechanics).distanceTo(from), 1.0E-9, "$mechanics")
        }
    }

    @Test
    fun `it hits further beside a box the longer it has flown, on old versions at once`() {
        val entity = TestLevel(TestWorld.flat()).player(TestWorld.feet(6, 1, 0))
        for (ticks in 0..12) {
            entity.tickCount = ticks
            val margin = ProjectileUtil.computeMargin(entity).toDouble()
            assertEquals(margin, Launch.marginAfter(ticks.toDouble(), Mechanics.MODERN), 1.0E-6, "after $ticks")
            assertEquals(0.3, Launch.marginAfter(ticks.toDouble(), Mechanics.V1_8))
        }
    }
}
