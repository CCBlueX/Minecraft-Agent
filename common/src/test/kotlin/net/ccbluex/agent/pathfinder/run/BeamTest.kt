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

import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_3.toMinecraft
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LadderBlock
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.SplittableRandom
import kotlin.math.abs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 */
internal class BeamTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @ParameterizedTest
    @ValueSource(floats = [90f, 40f])
    fun `beam produces an exact replayable run within turn limits`(maxTurn: Float) {
        val world = TestWorld()
            .fill(0, 0, 0, 3, 0, 1)
            .fill(7, 0, 0, 9, 0, 1)
            .fill(13, 0, 1, 16, 0, 2)
            .fill(20, 0, 0, 24, 0, 2)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(23, 1, 1)
        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = NearDestination(goal, 0.8),
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = maxTurn,
        )
        while (!course.field.isDone) course.field.advance()
        val first = Pass(course, null, SplittableRandom(0))
        while (first.advance()) continue
        val guide = assertNotNull(first.run)
        val beam = Beam(course, guide, SplittableRandom(1), width = 240)
        while (beam.advance()) continue
        val run = beam.run ?: guide

        assertTrue(
            course.outerEntryTick(run) < course.outerEntryTick(guide) ||
                (course.outerEntryTick(run) == course.outerEntryTick(guide) && run.ticks.size <= guide.ticks.size),
        )
        val motion = PlayerMotion(world.terrain())
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        var prevYaw = run.ticks.first().yRot
        for (i in run.ticks.indices) {
            val tick = run.ticks[i]
            if (i > 0) {
                assertTrue(abs(Mth.wrapDegrees(tick.yRot - prevYaw)) <= maxTurn + 0.16f)
            }
            if (tick.isJumping) {
                assertTrue(motion.onGround, "Mid-air jump at tick $i")
            }
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            assertTrue(course.isSafe(motion), "Unsafe motion at tick $i")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5), "Drift at tick $i")
            prevYaw = tick.yRot
        }
        assertTrue(course.isAtGoal(motion))
        assertTrue(course.canStop(motion))
        assertTrue(run.ahead(0).isNotEmpty())
    }

    @Test
    fun `beam polishes a ladder climb run with zero replay drift`() {
        val ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
        val world = TestWorld()
            .fill(0, 0, -1, 5, 0, 1)
            .fill(4, 1, -1, 4, 3, 1)
            .fill(3, 1, 0, 3, 3, 0, ladder)
            .fill(4, 3, -1, 9, 3, 1)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(8, 4, 0)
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
        val first = Pass(course, null, SplittableRandom(0))
        while (first.advance()) continue
        val guide = assertNotNull(first.run)
        val beam = Beam(course, guide, SplittableRandom(1), width = 320, tubeWidth = 4.0, tubeHeight = 2.8)
        while (beam.advance()) continue
        val run = beam.run ?: guide

        assertTrue(
            course.outerEntryTick(run) < course.outerEntryTick(guide) ||
                (course.outerEntryTick(run) == course.outerEntryTick(guide) && run.ticks.size <= guide.ticks.size),
        )
        val motion = PlayerMotion(world.terrain())
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        for (i in run.ticks.indices) {
            val tick = run.ticks[i]
            if (tick.isJumping) {
                assertTrue(motion.onGround || motion.isOnClimbable, "Invalid jump at tick $i")
            }
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            assertTrue(course.isSafe(motion), "Unsafe motion at tick $i")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5), "Drift at tick $i")
        }
        assertTrue(course.isAtGoal(motion))
        assertTrue(course.canStop(motion))
    }

    @Test
    fun `windowed beam from a nonzero start tick replays with zero drift`() {
        val world = TestWorld()
            .fill(0, 0, 0, 3, 0, 1)
            .fill(7, 0, 0, 9, 0, 1)
            .fill(13, 0, 1, 16, 0, 2)
            .fill(20, 0, 0, 24, 0, 2)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(23, 1, 1)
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
        val first = Pass(course, null, SplittableRandom(0))
        while (first.advance()) continue
        val guide = assertNotNull(first.run)
        val startTick = guide.ticks.size / 2
        val beam = Beam(
            course = course,
            guide = guide,
            random = SplittableRandom(2),
            width = 320,
            window = Beam.Focus(startTick = startTick, focusEnd = guide.ticks.size, focusWidth = 640),
        )
        while (beam.advance()) continue
        val run = beam.run ?: guide
        assertTrue(
            course.outerEntryTick(run) < course.outerEntryTick(guide) ||
                (course.outerEntryTick(run) == course.outerEntryTick(guide) && run.ticks.size <= guide.ticks.size),
        )
        val motion = PlayerMotion(world.terrain())
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        for (i in run.ticks.indices) {
            val tick = run.ticks[i]
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            assertTrue(course.isSafe(motion), "Unsafe motion at tick $i")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5), "Drift at tick $i")
        }
        assertTrue(course.isAtGoal(motion))
        assertTrue(course.canStop(motion))
    }
}
