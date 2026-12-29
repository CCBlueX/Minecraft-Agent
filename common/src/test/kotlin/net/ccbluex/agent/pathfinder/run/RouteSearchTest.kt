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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.walk.TestCourse
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.found
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_3.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.BubbleColumnBlock
import net.minecraft.world.level.block.LadderBlock
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    }

    private fun search(world: TestWorld, start: Vec3, goal: Vec3, radius: Double = 0.6): Outcome<Run> {
        val destination = NearDestination(goal, radius)
        val course = Course(
            terrain = world.terrain(), position = start, yRot = 0f, goal = destination,
            traits = MotionTraits.DEFAULT, maxFall = 3, viewStep = 0.15f, maxTurn = 90f,
        )
        return RouteSearch(course, seed = 0, deadline = Long.MAX_VALUE).advanceToEnd()
    }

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

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a 1_8 run avoids water`() {
        val world = TestWorld().apply { mechanics = Mechanics.V1_8 }
            .fill(0, 0, 0, 3, 0, 0).fill(4, 0, -4, 7, 0, 4).fill(8, 0, 0, 11, 0, 0)
            .fill(5, 1, -1, 6, 3, 1, Blocks.WATER.defaultBlockState())
        val d = MotionTraits.DEFAULT
        val traits = MotionTraits(d.walkingSpeed, d.jumpStrength, 0f, Mechanics.V1_8)
        val course = Course(
            terrain = world.terrain(), position = TestWorld.feet(0, 1, 0), yRot = 0f,
            goal = NearDestination(TestWorld.feet(11, 1, 0), 0.6), traits = traits,
            maxFall = 3, viewStep = 0.15f, maxTurn = 90f,
        )
        val run = found(RouteSearch(course, seed = 0, deadline = Long.MAX_VALUE).advanceToEnd())
        val w = PlayerMotion.HALF_WIDTH
        assertNull(run.ticks.map { it.position }.firstOrNull(AABB(5 - w, 0.9, -1 - w, 7 + w, 4.001, 2 + w)::contains))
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

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run avoids a soul sand bridge when a stone one runs beside it`() {
        val soulSand = Blocks.SOUL_SAND.defaultBlockState()
        val world = TestWorld()
            .fill(0, 0, -1, 2, 0, 4)
            .fill(3, 0, 0, 16, 0, 0, soulSand)
            .fill(3, 0, 3, 16, 0, 3)
            .fill(17, 0, -1, 20, 0, 4)
        val run = found(search(world, TestWorld.feet(0, 1, 1), TestWorld.feet(19, 1, 1)))
        assertTrue(run.ticks.any { it.position.x in 6.0..14.0 && it.position.z > 2.0 }, "Took soul sand path")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run drops onto slime and bounces up onto a high platform`() {
        val world = TestWorld()
            .fill(0, 8, 0, 2, 8, 0)
            .fill(4, 0, -1, 6, 0, 1, Blocks.SLIME_BLOCK.defaultBlockState())
            .fill(8, 3, -1, 12, 3, 1)
        val start = TestWorld.feet(0, 9, 0)
        val goal = TestWorld.feet(11, 4, 0)
        val run = found(search(world, start, goal))
        val motion = PlayerMotion(world.terrain())
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        var bouncedUp = false
        for (tick in run.ticks) {
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            if (motion.onGround && motion.deltaY > 0.5) bouncedUp = true
            assertTrue(motion.landingFall <= 3.95, "Unsafe fall ${motion.landingFall}")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5))
        }
        assertTrue(bouncedUp, "Expected slime rebound")
        assertTrue(motion.position.closerThan(goal, 0.6))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run climbs a ladder wall to reach a high platform`() {
        val ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
        val world = TestWorld()
            .fill(0, 0, -1, 5, 0, 1)
            .fill(4, 1, -1, 4, 4, 1)
            .fill(3, 1, 0, 3, 4, 0, ladder)
            .fill(4, 4, -1, 9, 4, 1)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(8, 5, 0)
        val run = found(search(world, start, goal))
        val motion = PlayerMotion(world.terrain())
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        var climbed = false
        for (tick in run.ticks) {
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            if (motion.isOnClimbable) climbed = true
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5))
        }
        assertTrue(climbed, "Expected run to use the ladder")
        assertTrue(motion.position.closerThan(goal, 0.6))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run enters the center of a standable goal despite a wide radius`() {
        val world = TestWorld().fill(0, 0, -1, 14, 0, 1)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(12, 1, 0)
        val run = found(search(world, start, goal, radius = 1.4))
        val end = run.ticks.last().position
        assertTrue(hypot(end.x - goal.x, end.z - goal.z) < 0.52, "Stopped too far from goal center: $end")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `route search reserves time for beam polishing before a tight deadline`() {
        val world = TestWorld()
            .fill(0, 0, 0, 3, 0, 1)
            .fill(7, 0, 0, 9, 0, 1)
            .fill(13, 0, 1, 16, 0, 2)
            .fill(20, 0, 0, 24, 0, 2)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(23, 1, 1)
        val course = Course(
            terrain = world.terrain(), position = start, yRot = 0f, goal = NearDestination(goal, 0.8),
            traits = MotionTraits.DEFAULT, maxFall = 3, viewStep = 0.15f, maxTurn = 90f,
        )
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1200)
        val routeSearch = RouteSearch(course, seed = 0, deadline = deadline)
        val polishingField = RouteSearch::class.java.getDeclaredField("polishing").apply { isAccessible = true }
        var enteredBeam = false
        var outcome: Outcome<Run> = Outcome.Searching
        while (outcome == Outcome.Searching) {
            outcome = routeSearch.advance()
            if (polishingField.getBoolean(routeSearch)) enteredBeam = true
        }
        val run = found(outcome)
        assertTrue(enteredBeam, "Expected RouteSearch to enter Beam polishing before deadline")
        assertTrue(run.ticks.isNotEmpty())
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run clamps a raised goal center inside the standable pad below`() {
        val world = TestWorld().fill(0, 0, -1, 14, 0, 1)
        val start = TestWorld.feet(0, 1, 0)
        val raisedGoal = Vec3(12.5, 2.05, 0.5)
        val run = found(search(world, start, raisedGoal, radius = 1.4))
        val end = run.ticks.last().position
        assertTrue(hypot(end.x - raisedGoal.x, end.z - raisedGoal.z) < 0.52, "Stopped too far horizontally: $end")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run catches twisting vines to survive a deep drop`() {
        val vine = Blocks.TWISTING_VINES_PLANT.defaultBlockState()
        val world = TestWorld()
            .fill(0, 12, -1, 3, 12, 1)
            .fill(6, 0, -1, 12, 0, 1)
            .fill(6, 1, 0, 6, 3, 0, vine)
        val start = TestWorld.feet(0, 13, 0)
        val goal = TestWorld.feet(11, 1, 0)
        val run = found(search(world, start, goal))
        val motion = PlayerMotion(world.terrain())
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        var caughtVine = false
        for (tick in run.ticks) {
            val prevPeak = motion.peakY
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            if (motion.isOnClimbable || (!motion.onGround && prevPeak - motion.peakY > 4.0)) caughtVine = true
            assertTrue(motion.landingFall <= 3.95, "Unsafe fall ${motion.landingFall}")
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5))
        }
        assertTrue(caughtVine, "Expected mid-air twisting vine catch")
        assertTrue(motion.position.closerThan(goal, 0.6))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a run rides an upward bubble column onto a high platform`() {
        val upColumn = Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false)
        val world = TestWorld()
            .fill(0, 0, -1, 5, 0, 1)
            .fill(3, 0, -1, 5, 0, 1, Blocks.SOUL_SAND.defaultBlockState())
            .fill(4, 1, 0, 4, 5, 0, upColumn)
            .fill(5, 1, -1, 5, 5, 1)
            .fill(5, 5, -1, 10, 5, 1)
            .fill(3, 1, -1, 4, 5, -1)
            .fill(3, 1, 1, 4, 5, 1)
        val start = TestWorld.feet(0, 1, 0)
        val goal = TestWorld.feet(9, 6, 0)
        val run = found(search(world, start, goal))
        val motion = PlayerMotion(world.terrain())
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        var usedWater = false
        for (tick in run.ticks) {
            motion.tick(tick.yRot, tick.forward, tick.strafe, tick.isJumping, tick.isForward)
            if (motion.isInWater) usedWater = true
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5))
        }
        assertTrue(usedWater, "Expected run to ride upward bubble column")
        assertTrue(motion.position.closerThan(goal, 0.6))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `solid packed ice wall beside plain ground does not grant ice launch friction`() {
        val ice = Blocks.PACKED_ICE.defaultBlockState()
        val world = TestWorld()
            .fill(0, 0, -1, 4, 0, 1)
            .fill(2, 0, 1, 2, 2, 1, ice)
        val terrain = world.terrain()
        val clearance = Clearance(terrain, 1.25, canClimb = true, canSwim = true)
        val spots = Spots(terrain, clearance, canClimb = true, canSwim = true)
        val besideWall = assertNotNull(spots.at(2, 1, 0))
        assertEquals(PlayerMotion.PLAIN_FRICTION, besideWall.launchFriction)
        assertFalse(besideWall.canIceBoost)
    }
}
