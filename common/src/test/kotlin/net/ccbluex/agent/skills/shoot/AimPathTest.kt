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
import net.ccbluex.agent.prediction.Prediction
import net.ccbluex.agent.prediction.Sample
import net.ccbluex.agent.prediction.Velocity
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.world.entity.LivingEntity
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * Where players are aimed at some ticks ahead, by how they move and what is around them. The floor's top is at y 0.
 *
 * From LiquidBounce: [AutoBowMotionPredictorTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictorTest.kt#L40-L377)
 */
class AimPathTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val RUNNING = Sample.ON_GROUND or Sample.SPRINTING
    }

    private fun floor(maxZ: Int = 20) = TestWorld().fill(-20, -1, -20, 20, -1, maxZ)

    private fun path(world: TestWorld, eye: Vec3, configure: Movement.() -> Unit): AimPath {
        val kinematics = Movement().apply(configure).kinematics()
        return AimPath.of(Prediction.of(TestLevel(world).toAgent(), null, kinematics, eye), eye)
    }

    @Test
    fun `who stands is aimed at where it stands`() {
        val feet = Vec3(3.5, 0.0, 4.5)
        val path = path(floor(), eye = Vec3(3.5, 1.62, -12.0)) { pos = feet }
        assertTrue(path.positionAt(15.0).distanceTo(feet) < 1.0E-6)
        assertTrue(path.hitChanceAt(15.0) > 0.85)
    }

    @Test
    fun `who has stood for long is likelier to stay`() {
        val eye = Vec3(0.5, 1.62, -12.0)
        val settled = path(floor(), eye) { stillTicks = 30 }
        val paused = path(floor(), eye) { stillTicks = 4 }
        val feet = settled.positionAt(20.0)
        assertTrue(settled.hitChanceAt(feet, 20.0) > paused.hitChanceAt(feet, 20.0) + 0.08)
    }

    @Test
    fun `a runner goes on the way it runs`() {
        val path = path(floor(), eye = Vec3(0.5, 1.62, -20.0)) {
            velocity = Velocity(0.28, 0.0, 0.0)
            yRot = -90f
            flags = RUNNING
        }
        val later = path.positionAt(10.0)
        assertTrue(later.x in 2.6..3.7, "runs to $later")
        assertTrue(abs(later.z - 0.5) < 0.2, "runs to $later")
        assertTrue(later.y in -0.05..0.45, "runs to $later")
    }

    @Test
    fun `a jump rises and lands`() {
        val path = path(floor(), eye = Vec3(0.5, 1.62, -18.0)) {
            pos = Vec3(0.5, 0.42, 0.5)
            velocity = Velocity(0.26, Velocity.fall(LivingEntity.BASE_JUMP_POWER.toDouble()), 0.0)
            yRot = -90f
            flags = Sample.SPRINTING
        }
        assertTrue(path.positionAt(5.0).y > 0.95)
        assertTrue(abs(path.positionAt(12.0).y) < 0.35)
    }

    @Test
    fun `a wall is slid along, not run through`() {
        val path = path(floor().fill(2, 0, -10, 2, 1, 10), eye = Vec3(-12.0, 1.62, 0.5)) {
            velocity = Velocity(0.2, 0.0, 0.2)
            yRot = -45f
            flags = RUNNING
        }
        val later = path.positionAt(14.0)
        assertTrue(later.x < 1.85, "slides to $later")
        assertTrue(later.z > 2.0, "slides to $later")
    }

    @Test
    fun `slabs are stepped up`() {
        val slabs = floor().fill(2, 0, -5, 12, 0, 5, Blocks.SMOOTH_STONE_SLAB.defaultBlockState())
        val path = path(slabs, eye = Vec3(0.5, 1.62, -18.0)) {
            velocity = Velocity(0.25, 0.0, 0.0)
            yRot = -90f
            flags = RUNNING
        }
        val later = path.positionAt(10.0)
        assertTrue(later.x > 1.8, "steps to $later")
        assertTrue(later.y in 0.45..0.78, "steps to $later")
    }

    @Test
    fun `a bridge over the void is followed round its corner`() {
        val bridge = TestWorld().fill(0, -1, 0, 3, -1, 0).fill(3, -1, 0, 3, -1, 10)
        val path = path(bridge, eye = Vec3(-10.0, 4.0, -10.0)) {
            pos = Vec3(1.5, 0.0, 0.5)
            velocity = Velocity(0.26, 0.0, 0.0)
            yRot = -45f
            flags = RUNNING
        }
        val later = path.positionAt(16.0)
        assertTrue(later.x < 4.5, "goes to $later")
        assertTrue(later.z > 1.5, "goes to $later")
    }

    @Test
    fun `a runner turns to where it looks`() {
        val path = path(floor(), eye = Vec3(-15.0, 1.62, -15.0)) {
            velocity = Velocity(0.26, 0.0, 0.0)
            yRot = -45f
            turnRate = 2.0
            flags = RUNNING
        }
        assertTrue(path.positionAt(12.0).z > 1.2)
    }

    @Test
    fun `who strafes to and fro comes back to the middle`() {
        val path = path(floor(), eye = Vec3(0.5, 1.62, -16.0)) {
            pos = Vec3(1.5, 0.0, 0.5)
            velocity = Velocity(0.24, 0.0, 0.0)
            straightness = 0.35
            reversals = 3
            confinement = 2.0
            center = Vec3(0.5, 0.0, 0.5)
        }
        assertTrue(path.positionAt(12.0).x < 2.2)
    }

    @Test
    fun `a fighter knocked back returns to its opponent`() {
        val path = path(floor(), eye = Vec3(15.0, 1.62, 3.0)) {
            velocity = Velocity(0.0, 0.0, -0.10)
            nearestOther = OtherPlayer(Vec3(0.5, 0.0, 5.0), distance = 4.5, velocity = Vec3.ZERO)
            airShare = 0.30
        }
        assertTrue(path.positionAt(12.0).z > 0.8)
    }

    @Test
    fun `knockback ends soon`() {
        val path = path(floor(), eye = Vec3(15.0, 1.62, 0.5)) {
            velocity = Velocity(0.0, 0.0, -0.32)
        }
        assertTrue(path.positionAt(12.0).z > -1.0)
    }

    @Test
    fun `who strafes in a duel with bows keeps going, unlike up close`() {
        fun strafing(eye: Vec3) = path(floor(maxZ = 34), eye) {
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
        val level = TestLevel(floor()).toAgent()
        val runner = Movement().apply {
            velocity = Velocity(0.26, 0.0, 0.10)
            yRot = -80f
            flags = RUNNING
        }
        val eye = Vec3(-14.0, 1.62, -14.0)
        val nanos = (1..10).minOf {
            val start = System.nanoTime()
            repeat(100) { AimPath.of(Prediction.of(level, null, runner.kinematics(), eye), eye).positionAt(12.0) }
            (System.nanoTime() - start) / 100
        }
        assertTrue(nanos < 1_000_000, "takes $nanos ns")
    }

    @Test
    fun `who swims or climbs neither falls nor runs off`() {
        val path = path(TestWorld(), eye = Vec3(0.5, 6.62, -15.0)) {
            pos = Vec3(0.5, 5.0, 0.5)
            velocity = Velocity(0.10, 0.0, 0.0)
            flags = Sample.SLOWED
        }
        assertTrue(abs(path.positionAt(12.0).y - 5.0) < 0.1)
    }
}
