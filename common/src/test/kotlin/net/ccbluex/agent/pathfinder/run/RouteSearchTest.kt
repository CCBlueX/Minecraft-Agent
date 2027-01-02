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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.distSqr
import net.ccbluex.agent.navigation.walk.TestCourse
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.found
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.SpeleothemBlock
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
internal fun TestWorld.searchRun(
    start: Vec3,
    destination: Destination,
    traits: MotionTraits = MotionTraits.DEFAULT,
    riskyJumps: Boolean = true,
    threads: Int = 3,
    maxFall: Int = 3,
): Outcome<Run> {
    val course = Course(
        terrain = terrain(), position = start, yRot = 0f, goal = destination,
        traits = traits, maxFall = maxFall, viewStep = 0.15f, maxTurn = 90f, riskyJumps = riskyJumps,
    )
    return RouteSearch(course, threads, budget = 30_000_000L, seed = 0).advanceToEnd()
}

/**
 * @agent claude-opus-5-6
 */
internal class RouteSearchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val HUMAN_RECORD = 409
    }

    private fun search(
        world: TestWorld,
        start: Vec3,
        goal: Vec3,
        radius: Double = 0.6,
        riskyJumps: Boolean = true,
        threads: Int = 3,
        traits: MotionTraits = MotionTraits.DEFAULT,
    ): Outcome<Run> =
        world.searchRun(start, NearDestination(goal, radius), traits, riskyJumps = riskyJumps, threads = threads)

    @Test
    fun `a run over a parkour course is quicker than the human record`() {
        val course = TestCourse.read("forest_13")
        val run = found(search(course.world, course.start, Vec3.atBottomCenterOf(course.goal), radius = 1.5))
        assertTrue(run.ticks.size < HUMAN_RECORD, "Took ${run.ticks.size} ticks")
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    @ParameterizedTest
    @ValueSource(strings = ["lava", "magma_block", "cobweb", "ladder"])
    fun `a run touches nothing that hurts and climbs nothing`(name: String) {
        val block = Blocks::class.java.getField(name.uppercase()).get(null) as Block
        val (bottom, top) = if (block == Blocks.MAGMA_BLOCK) 0 to 0 else 1 to 3
        val width = if (block == Blocks.LADDER) 0.0 else PlayerMotion.HALF_WIDTH
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0).fill(4, 0, -4, 7, 0, 4).fill(8, 0, 0, 11, 0, 0)
            .fill(5, bottom, -1, 6, top, 1, block.defaultBlockState())

        val run = found(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(11, 1, 0)))
        val touched = AABB(5 - width, bottom - 0.1, -1 - width, 7 + width, top + 1.001, 2 + width)
        assertNull(run.ticks.map { it.position }.firstOrNull(touched::contains))
    }

    @ParameterizedTest
    @ValueSource(ints = [1, -1])
    fun `a run goes over carpets and down steep steps either way`(way: Int) {
        val world = TestWorld().fill(0, 0, 0, 3 * way, 0, 0)
            .fill(way, 1, 0, 2 * way, 1, 0, Blocks.MOSS_CARPET.defaultBlockState())
            .fill(4 * way, -3, 1, 4 * way, -3, 1).fill(5 * way, -6, 0, 8 * way, -6, 0)
        found(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(8 * way, -5, 0)))
    }

    @Test
    fun `a run bends around a pillar in its way`() {
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0).fill(5, 0, 0, 5, 4, 0).fill(7, 0, 0, 10, 0, 0)
        found(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(10, 1, 0)))
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    @ParameterizedTest
    @ValueSource(strings = ["lava", "cactus", "sweet_berry_bush"])
    fun `no run lands on what hurts to get further`(name: String) {
        val block = Blocks::class.java.getField(name.uppercase()).get(null) as Block
        val world = TestWorld().fill(0, 0, 0, 1, 0, 0).fill(7, 0, 0, 9, 0, 0)
            .fill(2, 0, 0, 6, 0, 0, block.defaultBlockState())
        assertIs<Outcome.Failed>(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(9, 1, 0)))
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @CsvSource("pointed_dripstone, UP, false", "icicle, UP, false", "pointed_dripstone, DOWN, true")
    fun `a run drops onto no tip that points up`(name: String, tip: Direction, isFound: Boolean) {
        val block = (Blocks::class.java.getField(name.uppercase()).get(null) as Block).defaultBlockState()
            .setValue(SpeleothemBlock.TIP_DIRECTION, tip)
        val world = TestWorld().fill(0, 3, 0, 1, 3, 0).fill(3, 0, -1, 9, 0, 1, block).fill(10, 0, -1, 12, 0, 1)
        val outcome = search(world, TestWorld.feet(0, 4, 0), TestWorld.feet(11, 1, 0))
        assertEquals(isFound, outcome is Outcome.Found)
    }

    @Test
    fun `a run that takes no risk goes around a drop`() {
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0).fill(7, 0, 0, 10, 0, 0).fill(2, -2, 1, 8, -2, 4)
        fun run(riskyJumps: Boolean) = found(
            search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(10, 1, 0), riskyJumps = riskyJumps),
        ).ticks.map { it.position }.count { it.x > 4.3 && it.x < 6.7 && it.z < 0.99 }

        assertTrue(run(riskyJumps = true) > 0)
        assertEquals(0, run(riskyJumps = false))
    }

    @Test
    fun `the same seed finds the same run with any number of threads`() {
        val world = TestWorld().fill(0, 0, 0, 2, 0, 1).fill(6, 0, 2, 8, 0, 3).fill(12, 1, 0, 14, 1, 1)
        val (alone, together) = listOf(1, 4).map { threads ->
            found(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(14, 2, 0), threads = threads))
                .ticks.map { it.position to it.yRot }
        }
        assertEquals(alone, together)
    }

    @Test
    fun `no run is found to a goal out of reach`() {
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0).fill(12, 0, 0, 14, 0, 0)
        assertIs<Outcome.Failed>(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(13, 1, 0)))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run drops down a three-block ledge without jumping`() {
        val world = TestWorld().fill(0, 4, 0, 3, 4, 0).fill(5, 1, 0, 9, 1, 0)
        val run = found(search(world, TestWorld.feet(0, 5, 0), TestWorld.feet(8, 2, 0)))
        val motion = PlayerMotion(world.terrain())
        motion.reset(TestWorld.feet(0, 5, 0), PlayerMotion.RESTING, onGround = true)
        var droppedWithoutJump = false
        for (tick in run.ticks) {
            val wasOnGround = motion.onGround
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            if (wasOnGround && !motion.onGround && !tick.isJumping) droppedWithoutJump = true
            assertTrue(motion.landingFall <= 3.95, "Unsafe fall ${motion.landingFall}")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5))
        }
        assertTrue(droppedWithoutJump, "Expected a non-jumping ledge drop")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run takes a safe jump drop onto a bottom slab`() {
        val slab = Blocks.STONE_SLAB.defaultBlockState()
        val world = TestWorld().fill(0, 4, 0, 3, 4, 0).fill(7, 2, 0, 10, 2, 0, slab)
        val run = found(search(world, TestWorld.feet(0, 5, 0), Vec3(9.5, 2.5, 0.5)))
        val motion = PlayerMotion(world.terrain())
        motion.reset(TestWorld.feet(0, 5, 0), PlayerMotion.RESTING, onGround = true)
        for (tick in run.ticks) {
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            assertTrue(motion.landingFall <= 3.95, "Unsafe fall ${motion.landingFall}")
        }
        assertTrue(motion.position.closerThan(Vec3(9.5, 2.5, 0.5), 0.6))
    }

    @Test
    fun `a run touches a box in the air`() {
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0).fill(7, 0, 0, 9, 0, 0)
        val box = BoxDestination(AABB(8.0, 3.5, 0.0, 9.0, 4.5, 1.0))
        val run = found(world.searchRun(TestWorld.feet(0, 1, 0), box))
        assertTrue(box.isReached(run.ticks.last().position))
        assertTrue(run.ticks.dropLast(1).none { box.isReached(it.position) })
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a search does not time out when the nanoTime deadline wraps`() {
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0)
        val destination = NearDestination(TestWorld.feet(3, 1, 0), 0.6)
        fun course() = Course(
            terrain = world.terrain(), position = TestWorld.feet(0, 1, 0), yRot = 0f, goal = destination,
            traits = MotionTraits.DEFAULT, maxFall = 3, viewStep = 0.15f, maxTurn = 90f, riskyJumps = true,
        )
        val started = Long.MAX_VALUE - 5L
        var now = started
        found(
            RouteSearch(
                course(), threads = 1, budget = 200_000, seed = 0, started = started, timeoutNanos = 1_000_000_000L,
            ) { now++ }.advanceToEnd(),
        )
        assertTrue(now < 0L)

        now = started
        val timedOut = assertIs<Outcome.Failed>(
            RouteSearch(
                course(), threads = 1, budget = 30_000_000L, seed = 0, started = started, timeoutNanos = 10L,
            ) { now++ }.advanceToEnd(),
        )
        assertEquals(Failure.TIMED_OUT, timedOut.failure)
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @ValueSource(doubles = [6.0, 6.1, 6.4, 6.5])
    fun `a run ends at a thin box wherever it is between blocks`(x: Double) {
        val world = TestWorld().fill(0, 0, 0, 12, 0, 0)
        val box = BoxDestination(AABB(x - 0.05, 1.0, 0.0, x + 0.05, 2.0, 1.0))
        val run = found(world.searchRun(TestWorld.feet(0, 1, 0), box))
        assertTrue(box.isReached(run.ticks.last().position))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a run ends where a destination of the host is reached far from its end`() {
        val world = TestWorld().fill(0, 0, 0, 7, 0, 0)
        val end = BlockPos(12, 1, 0)
        val sight = object : Destination {
            override val ends = listOf(Vec3.atBottomCenterOf(end))
            override fun isGoal(x: Int, y: Int, z: Int) = distance(x, y, z) == 0.0
            override fun distance(x: Int, y: Int, z: Int) = maxOf(sqrt(end.distSqr(x, y, z).toDouble()) - 6.0, 0.0)
        }
        val run = found(world.searchRun(TestWorld.feet(0, 1, 0), sight))
        assertTrue(sight.isReached(run.ticks.last().position))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a faster player jumps further`() {
        val world = TestWorld().fill(0, 0, 0, 10, 0, 1).fill(15, 0, 5, 18, 0, 6)
        val goal = TestWorld.feet(17, 1, 5)
        val fast = MotionTraits(walkingSpeed = 0.14f, MotionTraits.DEFAULT.jumpStrength, jumpBoostPower = 0f)
        assertIs<Outcome.Failed>(search(world, TestWorld.feet(0, 1, 0), goal))
        found(search(world, TestWorld.feet(0, 1, 0), goal, traits = fast))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a player that cannot walk still jumps to its goal`() {
        val frozen = MotionTraits(walkingSpeed = 0f, MotionTraits.DEFAULT.jumpStrength, jumpBoostPower = 0f)
        val world = TestWorld().fill(0, 0, 0, 12, 0, 1)
        found(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(11, 1, 0), traits = frozen))
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @ValueSource(floats = [0.055f, 0.07f, 0.1f])
    fun `the field of a slowed player keeps ways around the shortest`(walkingSpeed: Float) {
        val world = TestWorld().fill(-2, 0, -14, 42, 0, 14)
        val traits = MotionTraits(walkingSpeed, MotionTraits.DEFAULT.jumpStrength, jumpBoostPower = 0f)
        val field = Course(
            terrain = world.terrain(), position = TestWorld.feet(0, 1, 0), yRot = 0f,
            goal = NearDestination(TestWorld.feet(40, 1, 0), 0.6), traits = traits, maxFall = 3, viewStep = 0.15f,
            maxTurn = 90f,
        ).field
        while (!field.isDone) field.advance()
        val beside = PlayerMotion(world.terrain())
        beside.reset(TestWorld.feet(20, 1, 12), PlayerMotion.RESTING, onGround = true)
        assertNotNull(field.spotOf(beside))
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @CsvSource("3, 3", "4, 1")
    fun `a run drops off a corner onto the only floor`(x: Int, z: Int) {
        val world = TestWorld().fill(-5, 3, -5, 0, 3, 0).fill(x, 0, z, x + 5, 0, z + 5)
        found(search(world, TestWorld.feet(-5, 4, 0), TestWorld.feet(x + 3, 1, z + 3)))
    }
}
