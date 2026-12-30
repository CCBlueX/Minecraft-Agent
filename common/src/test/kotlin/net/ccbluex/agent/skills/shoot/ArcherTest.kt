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
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.v26_3.toAgent
import net.minecraft.world.entity.decoration.ArmorStand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * An [Archer] at (0, 1, 0) who watches a player and shoots at it, the arrows flown by [SimulatedArrow].
 */
class ArcherTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val SPRINT = Vec3(0.2806, 0.0, 0.0)
        private val BOW = Shot(3.0)
    }

    private class Range(world: TestWorld = TestWorld.flat(), feet: Vec3 = TestWorld.feet(-10, 1, 22)) {
        val level = TestLevel(world)
        private val shooter = level.player(TestWorld.feet(0, 1, 0))
        private val runner = level.player(feet, yRot = -90f).apply { isSprinting = true }
        private val own = TestBody(shooter)
        var latency = 0
        val archer = Archer(object : Body by own {
            override val latencyMillis get() = latency
        })
        val target = runner.toAgent()

        fun move(step: Vec3) {
            val pos = target.position().add(step)
            runner.setPos(pos.x, pos.y, pos.z)
        }

        fun watch(ticks: Int, step: Vec3 = SPRINT) = repeat(ticks) {
            move(step)
            archer.tick(listOf(own.player, target))
        }

        fun hover() = runner.setOnGround(false)

        fun look(rotation: ViewRotation) {
            shooter.yRot = rotation.yRot
            shooter.xRot = rotation.xRot
        }

        /**
         * The view that hits the target when it stops now.
         */
        fun viewOfTarget(): ViewRotation {
            val launch = Launch(target.level(), own.player, own.player.eyePosition, BOW)
            return assertNotNull(launch.flightTo { target.position().add(0.0, 0.9, 0.0) }).rotation
        }

        /**
         * Whether an arrow along [rotation] that leaves next tick hits the target, who goes on by [step] a tick.
         */
        fun hits(rotation: ViewRotation, step: Vec3 = SPRINT): Boolean {
            val from = own.player.eyePosition.subtract(0.0, 0.1, 0.0)
            val velocity = Vec3.directionFromRotation(rotation.xRot, rotation.yRot).scale(BOW.speed)
            val arrow = SimulatedArrow(target.level(), from, velocity, collideEntities = false)
            move(step)
            return (1..40).any {
                move(step)
                val pos = arrow.pos
                arrow.tick()
                target.boundingBox.clip(pos, arrow.pos) != null
            }
        }
    }

    private class Straight(override val origin: Vec3, private val step: Vec3) : LearnedMotion, LearnedMotion.Way {
        override val age = 0
        override val packetAge = 0
        override val ways = listOf<LearnedMotion.Way>(this)
        override val weight = 1.0

        override fun offsetAt(ticks: Double): Vec3 = step.scale(ticks)
        override fun spreadAt(ticks: Double) = LearnedMotion.Spread(0.2, 0.2, 0.2, 0.0)
    }

    private fun Range.aim(clearance: Clearance = Clearance.WIDE, learned: LearnedMotion? = null) =
        archer.aim(target, BOW, delay = 1, clearance, learned)

    @Test
    fun `an arrow meets a runner who is somewhere else by then`() {
        val range = Range()
        range.watch(ticks = 40)
        val aim = assertNotNull(range.aim())
        assertTrue(aim.hitChance in 0.4..1.0, "hits with ${aim.hitChance}")
        assertTrue(range.hits(aim.rotation))
    }

    @Test
    fun `an arrow at where a runner is now misses`() {
        val range = Range()
        range.watch(ticks = 40)
        assertFalse(range.hits(range.viewOfTarget()))
    }

    @Test
    fun `a slow connection makes it aim further ahead`() {
        val range = Range()
        range.watch(ticks = 40)
        val soon = assertNotNull(range.archer.positionIn(range.target, 5.0))
        range.latency = 200
        val late = assertNotNull(range.archer.positionIn(range.target, 5.0))
        assertEquals(4 * SPRINT.x, late.x - soon.x, 0.2)
    }

    @Test
    fun `nothing is known about who was not seen moving`() {
        val range = Range()
        range.watch(ticks = 1)
        assertNull(range.archer.positionIn(range.target, 5.0))
        assertNull(range.aim())
        assertTrue(range.archer.shouldShoot(range.target, BOW, overheld = 0))
    }

    @Test
    fun `what was seen is forgotten when cleared`() {
        val range = Range()
        range.watch(ticks = 10)
        assertNotNull(range.archer.positionIn(range.target, 5.0))
        range.archer.clear()
        assertNull(range.archer.positionIn(range.target, 5.0))
    }

    @Test
    fun `a bow hardly drawn does not reach`() {
        val range = Range()
        range.watch(ticks = 10)
        assertNull(range.archer.aim(range.target, Shot(0.6), delay = 1, Clearance.ANY))
    }

    @Test
    fun `a wall leaves only a shot through it`() {
        val range = Range(TestWorld.flat().fill(-20, 1, 10, 20, 12, 10))
        range.watch(ticks = 10)
        assertNull(range.aim(Clearance.WIDE))
        assertNull(range.aim(Clearance.CLEAR))
        assertNotNull(range.aim(Clearance.ANY))
    }

    @Test
    fun `only players on their own feet are predicted`() {
        val range = Range()
        val stand = ArmorStand(range.level, 0.5, 1.0, 9.5)
        range.watch(ticks = 20)
        assertTrue(range.archer.canPredict(range.target))
        assertFalse(range.archer.canPredict(stand.toAgent()))
        range.hover()
        range.watch(ticks = 20)
        assertFalse(range.archer.canPredict(range.target))
    }

    @Test
    fun `the bow is let go once the view on the server hits`() {
        val range = Range()
        range.watch(ticks = 40)
        assertFalse(range.archer.shouldShoot(range.target, BOW, overheld = 0), "nobody aimed yet")
        repeat(4) {
            val aim = assertNotNull(range.aim())
            range.watch(ticks = 1)
            range.look(aim.rotation)
        }
        assertTrue(range.archer.shouldShoot(range.target, BOW, overheld = 0))
        range.look(range.viewOfTarget())
        assertFalse(range.archer.shouldShoot(range.target, BOW, overheld = 0))
    }

    @Test
    fun `a learned motion is weighed against the own prediction`() {
        val range = Range()
        range.watch(ticks = 40)
        val own = assertNotNull(range.aim()).rotation.yRot
        val turning = Straight(range.target.position(), SPRINT.reverse())
        val both = assertNotNull(range.aim(learned = turning)).rotation.yRot
        val here = range.viewOfTarget().yRot
        assertTrue(own < here, "leads to the left, $own of $here")
        assertTrue(both > own + 1f, "expects it to turn, $both instead of $own")
    }

    @Test
    fun `a learned motion does for who was not seen moving`() {
        val range = Range()
        range.watch(ticks = 1)
        val running = Straight(range.target.position(), SPRINT)
        val aim = assertNotNull(range.aim(learned = running))
        assertTrue(range.hits(aim.rotation))
    }
}
