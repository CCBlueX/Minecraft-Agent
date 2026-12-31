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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.OtherPlayer
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.prediction.Sample
import net.ccbluex.agent.prediction.Velocity
import net.ccbluex.agent.prediction.ground
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.LivingEntity
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * Where players are aimed at some ticks ahead, by how they move and what is around them. The floor's top is at y 0.
 *
 * From LiquidBounce: [AutoBowMotionPredictorTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictorTest.kt#L43-L410)
 */
class AimPointsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val RUNNING = Sample.ON_GROUND or Sample.SPRINTING
    }

    private fun points(
        world: TestWorld,
        eye: Vec3,
        mechanics: Mechanics = Mechanics.MODERN,
        configure: Movement.() -> Unit,
    ): AimPoints = Movement().apply(configure).aimPoints(world, eye, mechanics)

    @Test
    fun `who stands is aimed at where it stands`() {
        val feet = Vec3(3.5, 0.0, 4.5)
        val points = points(ground(), eye = Vec3(3.5, 1.62, -12.0)) { pos = feet }
        assertTrue(points.positionAt(15.0).distanceTo(feet) < 1.0E-6)
        assertTrue(points.hitChanceAt(15.0) > 0.85)
    }

    @Test
    fun `who has stood for long is likelier to stay`() {
        val eye = Vec3(0.5, 1.62, -12.0)
        val settled = points(ground(), eye) { stillTicks = 30 }
        val paused = points(ground(), eye) { stillTicks = 4 }
        val feet = settled.positionAt(20.0)
        assertTrue(settled.hitChanceAt(feet, 20.0) > paused.hitChanceAt(feet, 20.0) + 0.08)
    }

    @Test
    fun `who stands next to an enemy is likely to move`() {
        val eye = Vec3(0.5, 1.62, -20.0)
        val alone = points(ground(), eye) {}
        val fighting = points(ground(), eye) {
            nearestOther = OtherPlayer(Vec3(3.5, 0.0, 0.5), distance = 3.0, velocity = Vec3.ZERO)
        }
        assertTrue(fighting.hitChanceAt(12.0) < alone.hitChanceAt(12.0) - 0.2)
    }

    @Test
    fun `who comes closer or is slow is easier to hit, who turns around harder`() {
        fun hitChance(eye: Vec3 = Vec3(0.5, 1.62, -20.0), configure: Movement.() -> Unit = {}) =
            Movement.runner().apply(configure).aimPoints(ground(), eye).hitChanceAt(12.0)
        val across = hitChance()
        assertTrue(hitChance(eye = Vec3(-20.0, 1.62, 0.5)) > across + 0.1)
        assertTrue(hitChance { velocity = Velocity(0.12, 0.0, 0.0) } > across + 0.1)
        val turning = hitChance {
            recentTurn = 60.0
            reversals = 1
        }
        assertTrue(turning < across - 0.05)
    }

    @Test
    fun `an arrow over the head misses`() {
        for ((movement, height) in listOf(Movement() to 1.8, Movement.runner() to 1.8, Movement() to 0.6)) {
            val points = movement.aimPoints(ground(), eye = Vec3(0.5, 1.62, -20.0), height = height)
            val feet = points.positionAt(10.0)
            assertTrue(points.hitChanceAt(feet, 10.0) > 0.3)
            assertTrue(points.hitChanceAt(feet.add(0.0, 1.0 + height / 2.0, 0.0), 10.0) < 0.1)
        }
    }

    @Test
    fun `who does not move stands, on the ground or not, unless it falls`() {
        val eye = Vec3(0.5, 1.62, -12.0)
        val there = Vec3(0.5, 0.4, 0.5)
        fun later(fall: Double) = points(ground(), eye) {
            pos = there
            velocity = Velocity(0.0, fall, 0.0)
            flags = 0
        }.positionAt(6.0)
        assertEquals(there, later(fall = 0.0))
        assertEquals(0.0, later(fall = -0.1).y, 0.01)
    }

    @Test
    fun `old versions make a player easier to hit up close`() {
        val eye = Vec3(0.5, 1.62, -4.0)
        fun hitChance(mechanics: Mechanics, ticks: Double) =
            Movement.runner().aimPoints(ground(), eye, mechanics).hitChanceAt(ticks)
        assertTrue(hitChance(Mechanics.V1_8, 2.0) > hitChance(Mechanics.MODERN, 2.0) + 0.05)
        assertEquals(hitChance(Mechanics.V1_8, 12.0), hitChance(Mechanics.MODERN, 12.0), 0.01)
    }

    @Test
    fun `a runner goes on the way it runs`() {
        val later = Movement.runner().aimPoints(ground(), eye = Vec3(0.5, 1.62, -20.0)).positionAt(10.0)
        assertTrue(later.x in 2.6..3.7, "runs to $later")
        assertTrue(abs(later.z - 0.5) < 0.2, "runs to $later")
        assertTrue(later.y in -0.05..0.45, "runs to $later")
    }

    @Test
    fun `a jump rises and lands`() {
        val points = points(ground(), eye = Vec3(0.5, 1.62, -18.0)) {
            pos = Vec3(0.5, 0.42, 0.5)
            velocity = Velocity(0.26, Velocity.fall(LivingEntity.BASE_JUMP_POWER.toDouble()), 0.0)
            yRot = -90f
            flags = Sample.SPRINTING
        }
        assertTrue(points.positionAt(5.0).y > 0.95)
        assertTrue(abs(points.positionAt(12.0).y) < 0.35)
    }

    @Test
    fun `a wall is slid along, not run through`() {
        val points = points(ground().fill(2, 0, -10, 2, 1, 10), eye = Vec3(-12.0, 1.62, 0.5)) {
            velocity = Velocity(0.2, 0.0, 0.2)
            yRot = -45f
            flags = RUNNING
        }
        val later = points.positionAt(14.0)
        assertTrue(later.x < 1.85, "slides to $later")
        assertTrue(later.z > 2.0, "slides to $later")
    }

    @Test
    fun `slabs are stepped up`() {
        val slabs = ground().fill(2, 0, -5, 12, 0, 5, Blocks.SMOOTH_STONE_SLAB.defaultBlockState())
        val points = points(slabs, eye = Vec3(0.5, 1.62, -18.0)) {
            velocity = Velocity(0.25, 0.0, 0.0)
            yRot = -90f
            flags = RUNNING
        }
        val later = points.positionAt(10.0)
        assertTrue(later.x > 1.8, "steps to $later")
        assertTrue(later.y in 0.45..0.78, "steps to $later")
    }

    @Test
    fun `a bridge over the void is followed round its corner`() {
        val bridge = TestWorld().fill(0, -1, 0, 3, -1, 0).fill(3, -1, 0, 3, -1, 10)
        val points = points(bridge, eye = Vec3(-10.0, 4.0, -10.0)) {
            pos = Vec3(1.5, 0.0, 0.5)
            velocity = Velocity(0.26, 0.0, 0.0)
            yRot = -45f
            flags = RUNNING
        }
        val later = points.positionAt(16.0)
        assertTrue(later.x < 4.5, "goes to $later")
        assertTrue(later.z > 1.5, "goes to $later")
    }

    @Test
    fun `a runner turns to where it looks`() {
        val points = points(ground(), eye = Vec3(-15.0, 1.62, -15.0)) {
            velocity = Velocity(0.26, 0.0, 0.0)
            yRot = -45f
            turnRate = 2.0
            flags = RUNNING
        }
        assertTrue(points.positionAt(12.0).z > 1.2)
    }

    @Test
    fun `who strafes to and fro comes back to the middle`() {
        val points = points(ground(), eye = Vec3(0.5, 1.62, -16.0)) {
            pos = Vec3(1.5, 0.0, 0.5)
            velocity = Velocity(0.24, 0.0, 0.0)
            straightness = 0.35
            reversals = 3
            confinement = 2.0
            center = Vec3(0.5, 0.0, 0.5)
        }
        assertTrue(points.positionAt(12.0).x < 2.2)
    }

    @Test
    fun `a fighter knocked back returns to its opponent`() {
        val points = points(ground(), eye = Vec3(15.0, 1.62, 3.0)) {
            velocity = Velocity(0.0, 0.0, -0.10)
            nearestOther = OtherPlayer(Vec3(0.5, 0.0, 5.0), distance = 4.5, velocity = Vec3.ZERO)
            airShare = 0.30
        }
        assertTrue(points.positionAt(12.0).z > 0.8)
    }

    @Test
    fun `knockback ends soon`() {
        val points = points(ground(), eye = Vec3(15.0, 1.62, 0.5)) {
            velocity = Velocity(0.0, 0.0, -0.32)
        }
        assertTrue(points.positionAt(12.0).z > -1.0)
    }

    @Test
    fun `who strafes in a duel with bows keeps going, unlike up close`() {
        fun strafing(eye: Vec3) = points(ground(maxZ = 34), eye) {
            pos = Vec3(0.5, 0.0, 28.5)
            velocity = Velocity(0.14, 0.0, 0.12)
            yRot = 180f
        }
        val afar = strafing(eye = Vec3(0.5, 1.62, 0.5)).positionAt(12.0)
        val close = strafing(eye = Vec3(0.5, 1.62, 20.5)).positionAt(12.0)
        assertTrue(afar.x > close.x + 0.08, "$afar against $close")
    }

    @Test
    fun `a prediction takes less than a millisecond`() {
        val level = TestLevel(ground()).toAgent()
        val runner = Movement().apply {
            velocity = Velocity(0.26, 0.0, 0.10)
            yRot = -80f
            flags = RUNNING
        }
        val eye = Vec3(-14.0, 1.62, -14.0)
        val nanos = (1..10).minOf {
            val start = System.nanoTime()
            repeat(100) {
                val prediction = PlayerPrediction.of(level, null, runner.kinematics(), eye)
                AimPoints.of(prediction, height = 1.8, HALF_WIDTH, eye, Mechanics.MODERN).positionAt(12.0)
            }
            (System.nanoTime() - start) / 100
        }
        assertTrue(nanos < 1_000_000, "takes $nanos ns")
    }

    @Test
    fun `who swims or climbs neither falls nor runs off`() {
        val points = points(TestWorld(), eye = Vec3(0.5, 6.62, -15.0)) {
            pos = Vec3(0.5, 5.0, 0.5)
            velocity = Velocity(0.10, 0.0, 0.0)
            flags = Sample.SLOWED
        }
        assertTrue(abs(points.positionAt(12.0).y - 5.0) < 0.1)
    }
}
