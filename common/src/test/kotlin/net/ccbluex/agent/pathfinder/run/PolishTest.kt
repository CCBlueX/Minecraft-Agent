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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.found
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.simulation.BlockGrid
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.isHurtByMagma
import net.ccbluex.agent.simulation.isOverMagma
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import java.util.SplittableRandom
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 */
internal class PolishTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun vanillaGrid(world: TestWorld): BlockGrid = object : BlockGrid {
        override fun state(x: Int, y: Int, z: Int): BlockState = world.getBlockState(BlockPos(x, y, z))
        override fun shape(x: Int, y: Int, z: Int): VoxelShape =
            state(x, y, z).getCollisionShape(world, BlockPos(x, y, z))
    }

    @Test
    fun `magma only hurts while grounded without sneaking on the legacy support block`() {
        val world = TestWorld()
            .fill(0, 0, 0, 2, 0, 0)
            .fill(3, 0, 0, 5, 0, 0, Blocks.MAGMA_BLOCK.defaultBlockState())
        val motion = PlayerMotion(vanillaGrid(world))
        motion.reset(Vec3(3.5, 1.0, 0.5), PlayerMotion.RESTING, onGround = true)
        motion.tick(0f, 0, 0, jump = false, sprint = false, sneak = false)
        assertTrue(motion.isOverMagma())
        assertTrue(motion.isHurtByMagma())

        motion.tick(0f, 0, 0, jump = false, sprint = false, sneak = true)
        assertTrue(motion.isOverMagma())
        assertFalse(motion.isHurtByMagma())

        // Standing on stone with the body box grazing into the adjacent magma block does not hurt.
        motion.reset(Vec3(2.9, 1.0, 0.5), PlayerMotion.RESTING, onGround = true)
        motion.tick(0f, 0, 0, jump = false, sprint = false, sneak = false)
        assertFalse(motion.isOverMagma())
        assertFalse(motion.isHurtByMagma())
    }

    @Test
    fun `a run sneaks across a magma bridge without taking damage`() {
        val world = TestWorld()
            .fill(0, 0, 0, 1, 0, 0)
            .fill(2, 0, 0, 6, 0, 0, Blocks.MAGMA_BLOCK.defaultBlockState())
            .fill(7, 0, 0, 9, 0, 0)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(8, 1, 0)
        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = NearDestination(goal, 0.7),
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = 90f,
        )
        val run = found(RouteSearch(course, seed = 0, deadline = Long.MAX_VALUE).advanceToEnd())
        val motion = PlayerMotion(vanillaGrid(world))
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        var sneaked = false
        for (tick in run.ticks) {
            if (tick.isSneaking) sneaked = true
            motion.tick(
                yRot = tick.yRot,
                forward = tick.forward,
                strafe = tick.strafe,
                jump = tick.isJumping,
                sprint = tick.isForward,
                sneak = tick.isSneaking,
            )
            assertFalse(motion.isHurtByMagma(), "Magma damage at ${motion.position}")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5), "Drift at ${motion.position}")
        }
        assertTrue(sneaked, "Expected sneaking ticks over magma bridge")
        assertTrue(course.isAtGoal(motion))
    }

    @Test
    fun `a run clears a lava pit from the stone edge with exact vanilla motion parity`() {
        val world = TestWorld()
            .fill(0, 0, 0, 2, 0, 0)
            .fill(3, 0, -1, 5, 0, 1, Blocks.LAVA.defaultBlockState())
            .fill(6, 0, 0, 9, 0, 0)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(8, 1, 0)
        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = NearDestination(goal, 0.7),
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = 90f,
        )
        val run = found(RouteSearch(course, seed = 0, deadline = Long.MAX_VALUE).advanceToEnd())
        val motion = PlayerMotion(vanillaGrid(world))
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        for (tick in run.ticks) {
            motion.tick(
                yRot = tick.yRot,
                forward = tick.forward,
                strafe = tick.strafe,
                jump = tick.isJumping,
                sprint = tick.isForward,
                sneak = tick.isSneaking,
            )
            assertTrue(course.isSafe(motion), "Unsafe lava jump at ${motion.position}")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5), "Drift at ${motion.position}")
        }
        assertTrue(course.isAtGoal(motion))
    }

    @Test
    fun `higher water scale penalizes a water shortcut relative to a dry detour`() {
        val world = TestWorld()
            .fill(0, 0, 0, 2, 0, 0)
            .fill(3, -1, 0, 9, -1, 0)
            .fill(3, 0, 0, 9, 0, 0, Blocks.WATER.defaultBlockState())
            .fill(10, 0, 0, 12, 0, 0)
        val start = TestWorld.feet(0, 1, 0)
        val goal = NearDestination(TestWorld.feet(11, 1, 0), 0.7)
        val motion = PlayerMotion(world.terrain()).apply { reset(start, PlayerMotion.RESTING, onGround = true) }
        val normal = Field(world.terrain(), motion, goal, maxFall = 3, pace = Field.PACE, waterScale = 1.0)
        val dryBiased = Field(world.terrain(), motion, goal, maxFall = 3, pace = Field.PACE, waterScale = 2.4)
        while (!normal.isDone) normal.advance()
        while (!dryBiased.isDone) dryBiased.advance()
        assertTrue(
            dryBiased.ticks > normal.ticks + 15f,
            "Expected higher waterScale to increase water route cost: ${normal.ticks} vs ${dryBiased.ticks}",
        )
    }

    @Test
    fun `polish returns a safe zero-drift run never slower than its guide`() {
        val world = TestWorld()
            .fill(0, 0, 0, 4, 0, 1)
            .fill(8, 0, 0, 10, 0, 1)
            .fill(14, 0, 1, 17, 0, 2)
            .fill(21, 0, 0, 25, 0, 2)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(24, 1, 1)
        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = NearDestination(goal, 0.8),
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = 90f,
        )
        while (!course.field.isDone) course.field.advance()
        val pass = Pass(course, best = null, random = SplittableRandom(0))
        while (pass.advance()) continue
        val guide = assertNotNull(pass.run)
        val polish = Polish(course, guide, SplittableRandom(1), Long.MAX_VALUE)
        while (polish.advance()) continue
        val run = polish.best
        assertTrue(
            course.outerEntryTick(run) < course.outerEntryTick(guide) ||
                (course.outerEntryTick(run) == course.outerEntryTick(guide) && run.ticks.size <= guide.ticks.size),
        )
        val motion = PlayerMotion(vanillaGrid(world))
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        for (tick in run.ticks) {
            motion.tick(
                yRot = tick.yRot,
                forward = tick.forward,
                strafe = tick.strafe,
                jump = tick.isJumping,
                sprint = tick.isForward,
                sneak = tick.isSneaking,
            )
            assertTrue(course.isSafe(motion))
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5))
        }
        assertTrue(course.isAtGoal(motion))
        assertTrue(course.canStop(motion))
    }

    @Test
    fun `outer goal entry matches the full square horizontal box around a wide destination`() {
        val world = TestWorld().fill(0, 0, -3, 14, 0, 3)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(10, 1, 0)
        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = NearDestination(goal, 1.75),
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = 90f,
        )
        assertTrue(course.isInOuterGoal(goal.x - 1.95, goal.y, goal.z - 1.95))
        assertTrue(course.isInOuterGoal(goal.x, goal.y + 3.0, goal.z))
        assertFalse(course.isInOuterGoal(goal.x - 2.15, goal.y, goal.z))
        val cornerMotion = PlayerMotion(vanillaGrid(world)).apply {
            reset(Vec3(goal.x - 1.2, goal.y, goal.z), PlayerMotion.RESTING, onGround = true)
        }
        assertFalse(course.isAtGoal(cornerMotion), "Wide standable goal requires centered finish")
    }

    @Test
    fun `non-solid hazard ceilings use vanilla empty collision shape with zero replay drift`() {
        val world = TestWorld()
            .fill(0, 0, -1, 10, 0, 1)
            .fill(3, 3, -1, 7, 3, 0, Blocks.COBWEB.defaultBlockState())
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(9, 1, 0)
        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = NearDestination(goal, 0.7),
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = 90f,
        )
        val run = found(RouteSearch(course, seed = 0, deadline = Long.MAX_VALUE).advanceToEnd())
        val motion = PlayerMotion(vanillaGrid(world))
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        for (tick in run.ticks) {
            motion.tick(
                yRot = tick.yRot,
                forward = tick.forward,
                strafe = tick.strafe,
                jump = tick.isJumping,
                sprint = tick.isForward,
                sneak = tick.isSneaking,
            )
            assertTrue(course.isSafe(motion), "Unsafe cobweb ceiling tick at ${motion.position}")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5), "Drift at ${motion.position}")
        }
        assertTrue(course.isAtGoal(motion))
    }
}
