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
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.copyAtOnce
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Momentum
import net.ccbluex.agent.prediction.Way
import net.ccbluex.agent.prediction.Ways
import net.ccbluex.agent.skills.TestAgentBody
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.Pose
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.test.BeforeTest
import kotlin.test.assertNotNull

/**
 * @agent claude-opus-5-6
 */
class NativeAimControlTest : AimControlTest() {

    override val isNative = true

    @BeforeTest
    fun load() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    /**
     * Someone who runs over a [floor] and changes the keys now and then, under a low roof if it crawls, watched by the
     * library and by Kotlin.
     */
    private class Watched(floor: Block, pose: Pose, isClientSide: Boolean) {
        private val friction = floor.friction
        private val world = TestWorld.flat().fill(-40, 0, -40, 40, 0, 40, floor.defaultBlockState()).apply {
            if (pose == Pose.SWIMMING) fill(-40, 2, 12, 40, 2, 40)
        }
        private val level = TestLevel(world, isClientSide)
        private val shooter = TestAgentBody(level.player(TestWorld.feet(0, 1, 0)))
        private val runner = level.player(TestWorld.feet(-10, 1, 20), yRot = -90f)
        private val controls = listOf(
            AimControl(shooter.also { it.level.copyAtOnce() }),
            AimControl(KotlinBody(shooter)),
        )
        private val target = runner.toAgent()
        private val every = if (isClientSide) runner.type.updateInterval() else 1
        private var delta = Vec3.ZERO
        val pos: Vec3 get() = target.position()
        private var ticks = 0

        init {
            runner.isSprinting = pose == Pose.STANDING
            runner.pose = pose
            runner.refreshDimensions()
        }

        fun tick(keys: Vec3) {
            delta = delta.scale(Momentum.drag(onGround = true, friction))
                .add(keys.scale(Momentum.push(onGround = true, friction)))
            val next = pos.add(delta)
            runner.setPos(next.x, next.y, next.z)
            if (ticks++ % every == 0) runner.syncPacketPositionCodec(next.x, next.y, next.z)
            controls.forEach { it.tick(listOf(shooter.player, target)) }
        }

        fun aims(at: Player = target, mixture: Mixture? = null): List<Aim> =
            controls.map { assertNotNull(it.aimAt(at, drawTicks = 20, Clearance.ANY, mixture = mixture)) }

        fun arrives(): Player = level.player(TestWorld.feet(6, 1, 20)).toAgent()
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `the library aims at who runs over any ground as Kotlin does`() {
        for (floor in listOf(Blocks.STONE, Blocks.ICE, Blocks.BLUE_ICE, Blocks.SLIME_BLOCK)) {
            for (pose in listOf(Pose.STANDING, Pose.SWIMMING)) {
                for (isClientSide in listOf(false, true)) {
                    val watched = Watched(floor, pose, isClientSide)
                    repeat(60) { tick ->
                        watched.tick(KEYS[tick / 12])
                        if (tick < 10) return@repeat
                        val (native, kotlin) = watched.aims()
                        val name = "$floor $pose client=$isClientSide after $tick"
                        assertEquals(0f, native.rotation.yRot - kotlin.rotation.yRot, 0.001f, name)
                        assertEquals(0f, native.rotation.xRot - kotlin.rotation.xRot, 0.001f, name)
                        assertEquals(kotlin.hitChance, native.hitChance, 1.0E-4, name)
                    }
                }
            }
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a mixture the library cannot take is left to Kotlin`() {
        val watched = Watched(Blocks.STONE, Pose.STANDING, isClientSide = false)
        repeat(20) { watched.tick(KEYS[0]) }
        val aside = Way(1.0, Vec3(0.0, 0.0, 0.2))
        val arrived = watched.arrives()
        val late = watched.aims(arrived, Ways(arrived.position(), aside))
        val long = watched.aims(mixture = Ways(Vec3.ZERO, *Array(40) { if (it < 32) Way(0.0, Vec3.ZERO) else aside }))
        for ((native, kotlin) in listOf(late, long)) assertEquals(kotlin.rotation, native.rotation)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a mixture of an impossible age is as old as Kotlin takes it for`() {
        val watched = Watched(Blocks.STONE, Pose.STANDING, isClientSide = false)
        repeat(20) { watched.tick(KEYS[0]) }
        val aside = Way(1.0, Vec3(0.0, 0.0, 0.2))
        for (age in listOf(-1, 0, 1)) {
            val (native, kotlin) = watched.aims(mixture = Ways(watched.pos, aside, age = age, staleTicks = age))
            assertEquals(0f, native.rotation.yRot - kotlin.rotation.yRot, 0.001f, "$age")
            assertEquals(0f, native.rotation.xRot - kotlin.rotation.xRot, 0.001f, "$age")
        }
    }

    private companion object {
        val KEYS = listOf(
            Vec3(1.0, 0.0, 0.0), Vec3(0.7, 0.0, 0.7), Vec3.ZERO, Vec3(-0.5, 0.0, -0.8), Vec3(0.0, 0.0, 1.0),
        )
    }
}
