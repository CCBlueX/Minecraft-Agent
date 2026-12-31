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
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.TestAgentBody
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.launchMovement
import net.minecraft.world.entity.Pose
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * An [Archer] at (0, 1, 0) who watches a player and shoots at it with a drawn bow, the arrows flown by
 * [SimulatedArrow].
 */
class ArcherTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val SPRINT = Vec3(0.2806, 0.0, 0.0)
        private const val DRAWN = 20
    }

    /**
     * [handle] in a level with 1.8 rules.
     */
    private class OldBody(handle: AgentBody) : AgentBody by handle {
        override val level = object : Level by handle.level {
            override val mechanics = Mechanics.V1_8
        }
        private val playerThere = object : Player by handle.player {
            override fun level() = this@OldBody.level
        }
        override val launchMovement get() = playerThere.launchMovement
    }

    private class Range(
        world: TestWorld = TestWorld.flat(),
        feet: Vec3 = TestWorld.feet(-10, 1, 22),
        private val mechanics: Mechanics = Mechanics.MODERN,
    ) {
        private val level = TestLevel(world)
        private val shooter = level.player(TestWorld.feet(0, 1, 0))
        val runner = level.player(feet, yRot = -90f).apply { isSprinting = true }
        val handle = TestAgentBody(shooter)
        val body = if (mechanics == Mechanics.V1_8) OldBody(handle) else handle
        val archer = Archer(body)
        val target = runner.toAgent()

        /**
         * What the shooter moves a tick.
         */
        var drift = Vec3.ZERO

        private fun move(step: Vec3) {
            val pos = target.position().add(step)
            runner.setPos(pos.x, pos.y, pos.z)
            shooter.setOldPosAndRot()
            shooter.setDeltaMovement(drift.x, drift.y, drift.z)
            shooter.setPos(shooter.position().add(McVec3(drift.x, drift.y, drift.z)))
        }

        fun watch(ticks: Int, step: Vec3 = SPRINT) = repeat(ticks) {
            move(step)
            archer.tick(listOf(body.player, target))
        }

        fun look(rotation: ViewRotation) {
            shooter.yRot = rotation.yRot
            shooter.xRot = rotation.xRot
        }

        fun aim(clearance: Clearance = Clearance.WIDE, mixture: Mixture? = null) =
            archer.aimAt(target, DRAWN, clearance, mixture = mixture)

        /**
         * The view that hits the target when it stops now.
         */
        fun viewOfTarget(): ViewRotation {
            val eye = body.player.eyePosition
            val launch = Launch(target.level(), body.player, eye, source = eye.subtract(0.0, 0.1, 0.0), speed = 3.0)
            return assertNotNull(launch.flightTo { target.position().add(0.0, 0.9, 0.0) }).rotation
        }

        /**
         * Whether an arrow along [rotation] that leaves next tick hits the target, who goes on by [step] a tick. It
         * leaves as the game has it: 26.3 adds the movement of the shooter, 1.8 starts 0.16 to its right.
         */
        fun hits(rotation: ViewRotation, step: Vec3 = SPRINT): Boolean {
            move(step)
            val direction = Vec3.directionFromRotation(rotation.xRot, rotation.yRot)
            val right = Vec3.directionFromRotation(0f, rotation.yRot + 90f)
            val eye = body.player.eyePosition.subtract(0.0, 0.1, 0.0)
            val arrow = if (mechanics == Mechanics.V1_8) {
                SimulatedArrow(target.level(), eye.add(right.scale(0.16)), direction.scale(3.0), false)
            } else {
                SimulatedArrow(target.level(), eye, direction.scale(3.0).add(drift), false)
            }
            return (1..40).any {
                move(step)
                val pos = arrow.pos
                arrow.tick()
                target.boundingBox.clip(pos, arrow.pos) != null
            }
        }
    }

    /**
     * A player who goes on by [step] a tick for sure.
     */
    private class Straight(override val origin: Vec3, private val step: Vec3) : Mixture {
        override val age = 0
        override val staleTicks = 0
        override val modeCount = 1

        override fun weight(mode: Int) = 1.0
        override fun offsetAt(ticks: Double): Vec3 = step.scale(ticks)
        override fun offsetAt(mode: Int, ticks: Double): Vec3 = offsetAt(ticks)
        override fun deviationAt(mode: Int, ticks: Double) = Vec3(0.2, 0.2, 0.2)
        override fun correlationAt(mode: Int, ticks: Double) = 0.0
    }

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
    fun `who swims or sleeps is aimed at as low as it lies`() {
        for ((pose, step) in listOf(Pose.SWIMMING to SPRINT.scale(0.3), Pose.SLEEPING to Vec3.ZERO)) {
            val range = Range()
            range.runner.pose = pose
            range.runner.refreshDimensions()
            range.watch(ticks = 40, step = step)
            assertTrue(range.hits(assertNotNull(range.aim()).rotation, step), "$pose")
        }
    }

    @Test
    fun `an arrow keeps the movement of who shoots it, but not on old versions`() {
        val aims = Mechanics.entries.associateWith { mechanics ->
            val range = Range(feet = TestWorld.feet(0, 1, 30), mechanics = mechanics)
            range.drift = Vec3(0.28, 0.0, 0.0)
            range.watch(ticks = 20, step = Vec3.ZERO)
            val aim = assertNotNull(range.aim(), "$mechanics").rotation
            val ahead = assertNotNull(range.body.eyePositionInTicks(1))
            val straight = ViewRotation.fromVector(range.target.position().subtract(ahead)).yRot
            assertTrue(range.hits(aim, step = Vec3.ZERO), "$mechanics")
            aim.yRot - straight
        }
        assertTrue(aims.getValue(Mechanics.MODERN) > 4f, "aims against its own movement, $aims")
        assertTrue(aims.getValue(Mechanics.V1_8) in -0.5f..0f, "aims from its right hand, $aims")
    }

    @Test
    fun `a slow connection makes it aim further ahead`() {
        val range = Range()
        range.watch(ticks = 40)
        val soon = assertNotNull(range.archer.positionInTicks(range.target, 5.0))
        range.handle.latencyMillis = 200
        val late = assertNotNull(range.archer.positionInTicks(range.target, 5.0))
        assertEquals(4 * SPRINT.x, late.x - soon.x, 0.2)
    }

    @Test
    fun `nothing is known about who was not seen moving`() {
        val range = Range()
        range.watch(ticks = 1)
        assertTrue(range.archer.canPredict(range.target))
        assertNull(range.archer.positionInTicks(range.target, 5.0))
        assertNull(range.aim())
        assertFalse(range.archer.shouldShoot(range.target, DRAWN, overdrawnTicks = 20))
    }

    @Test
    fun `what was seen is forgotten when cleared`() {
        val range = Range()
        range.watch(ticks = 10)
        assertNotNull(range.archer.positionInTicks(range.target, 5.0))
        range.archer.clear()
        assertNull(range.archer.positionInTicks(range.target, 5.0))
    }

    @Test
    fun `a bow hardly drawn does not reach`() {
        val range = Range()
        range.watch(ticks = 10)
        assertNull(range.archer.aimAt(range.target, drawTicks = 5, Clearance.ANY))
        assertNull(range.archer.aimAt(range.target, drawTicks = 1, Clearance.ANY))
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
    fun `nothing is expected of who does not walk`() {
        val gliding = Range()
        gliding.watch(ticks = 20)
        gliding.runner.startFallFlying()
        assertFalse(gliding.archer.canPredict(gliding.target))
        assertNull(gliding.archer.positionInTicks(gliding.target, 5.0))
        assertNull(gliding.aim())

        val hovering = Range()
        hovering.runner.setOnGround(false)
        hovering.watch(ticks = 20)
        assertFalse(hovering.archer.canPredict(hovering.target))
        assertNull(hovering.archer.positionInTicks(hovering.target, 5.0))
        assertNull(hovering.aim())
    }

    @Test
    fun `the bow is let go once the view on the server hits`() {
        val range = Range()
        range.watch(ticks = 40)
        assertFalse(range.archer.shouldShoot(range.target, DRAWN, overdrawnTicks = 0), "nobody aimed yet")
        repeat(4) {
            val aim = assertNotNull(range.aim())
            range.watch(ticks = 1)
            range.look(aim.rotation)
        }
        assertTrue(range.archer.shouldShoot(range.target, DRAWN, overdrawnTicks = 0))
        range.look(range.viewOfTarget())
        assertFalse(range.archer.shouldShoot(range.target, DRAWN, overdrawnTicks = 0))
    }

    @Test
    fun `a mixture is weighed against what the archer saw`() {
        val range = Range()
        range.watch(ticks = 40)
        val own = assertNotNull(range.aim()).rotation.yRot
        val turning = Straight(range.target.position(), SPRINT.reverse())
        val both = assertNotNull(range.aim(mixture = turning)).rotation.yRot
        val here = range.viewOfTarget().yRot
        assertTrue(own < here, "leads to the left, $own of $here")
        assertTrue(both > own + 1f, "expects it to turn, $both instead of $own")
    }

    @Test
    fun `a mixture does for who was not seen moving`() {
        val range = Range()
        range.watch(ticks = 1)
        val running = Straight(range.target.position(), SPRINT)
        val aim = assertNotNull(range.aim(mixture = running))
        assertTrue(range.hits(aim.rotation))
    }
}
