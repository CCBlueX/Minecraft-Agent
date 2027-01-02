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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.walk.TestCourse
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.found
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
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
internal class RouteSearchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val HUMAN_RECORD = 409
        private const val BUDGET = 30_000_000L
    }

    private fun search(
        world: TestWorld,
        start: Vec3,
        goal: Vec3,
        radius: Double = 0.6,
        riskyJumps: Boolean = true,
        threads: Int = 3,
        traits: MotionTraits = MotionTraits.DEFAULT,
    ): Outcome<Run> {
        val destination = NearDestination(goal, radius)
        val course = Course(
            terrain = world.terrain(), position = start, yRot = 0f, goal = destination,
            traits = traits, maxFall = 3, viewStep = 0.15f, maxTurn = 90f, riskyJumps = riskyJumps,
        )
        return RouteSearch(course, threads, budget = BUDGET, seed = 0).advanceToEnd()
    }

    @Test
    fun `a run over a parkour course is quicker than the human record`() {
        val course = TestCourse.read("forest_13")
        val run = found(search(course.world, course.start, Vec3.atBottomCenterOf(course.goal), radius = 1.5))
        assertTrue(run.ticks.size < HUMAN_RECORD, "Took ${run.ticks.size} ticks")
    }

    @ParameterizedTest
    @ValueSource(strings = ["water", "magma_block", "cobweb", "ladder"])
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

    @Test
    fun `a run does not slide down honey`() {
        val honey = Blocks.HONEY_BLOCK.defaultBlockState()
        val world = TestWorld().fill(0, 1, -1, 32, 3, -1, honey).fill(0, 1, 1, 32, 3, 1, honey)
        for (x in 0..30 step 5) world.fill(x, 0, 0, x + 2, 0, 0)

        val run = found(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(32, 1, 0)))
        val inAir = run.ticks.map { it.position }.filter { it.y != 1.0 }
        assertTrue(inAir.all { it.z in PlayerMotion.HALF_WIDTH..1 - PlayerMotion.HALF_WIDTH })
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

    @Test
    fun `a run lands beside a vine without climbing it`() {
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0).fill(7, 0, 0, 7, 0, 0).fill(11, 0, 0, 14, 0, 0)
            .fill(7, 1, 0, 7, 2, 0, Blocks.VINE.defaultBlockState())
        val run = found(search(world, TestWorld.feet(0, 1, 0), TestWorld.feet(14, 1, 0)))
        assertNull(run.ticks.map { it.position }.firstOrNull(AABB(7.0, 0.9, 0.0, 8.0, 3.0, 1.0)::contains))
    }

    @ParameterizedTest
    @ValueSource(strings = ["lava", "magma_block", "cactus"])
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
                course(), threads = 1, budget = BUDGET, seed = 0, started = started, timeoutNanos = 10L,
            ) { now++ }.advanceToEnd(),
        )
        assertEquals(Failure.TIMED_OUT, timedOut.failure)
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
