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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.found
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.terrain.MotionGrid
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.BubbleColumnBlock
import net.minecraft.world.level.block.LadderBlock
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class RunTerrainTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun TestWorld.searchTo(start: Vec3, goal: Vec3): Outcome<Run> =
        searchRun(start, NearDestination(goal, 0.6))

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
        val run = found(
            world.searchRun(TestWorld.feet(0, 1, 0), NearDestination(TestWorld.feet(11, 1, 0), 0.6), traits),
        )
        val w = PlayerMotion.HALF_WIDTH
        assertNull(run.ticks.map { it.position }.firstOrNull(AABB(5 - w, 0.9, -1 - w, 7 + w, 4.001, 2 + w)::contains))
    }

    @Test
    fun `a run does not slide down honey`() {
        val honey = Blocks.HONEY_BLOCK.defaultBlockState()
        val world = TestWorld().fill(0, 1, -1, 32, 3, -1, honey).fill(0, 1, 1, 32, 3, 1, honey)
        for (x in 0..30 step 5) world.fill(x, 0, 0, x + 2, 0, 0)

        val run = found(world.searchTo(TestWorld.feet(0, 1, 0), TestWorld.feet(32, 1, 0)))
        val inAir = run.ticks.map { it.position }.filter { it.y != 1.0 }
        assertTrue(inAir.all { it.z in PlayerMotion.HALF_WIDTH..1 - PlayerMotion.HALF_WIDTH })
    }

    @Test
    fun `a run lands beside a vine without climbing it`() {
        val world = TestWorld().fill(0, 0, 0, 3, 0, 0).fill(7, 0, 0, 7, 0, 0).fill(11, 0, 0, 14, 0, 0)
            .fill(7, 1, 0, 7, 2, 0, Blocks.VINE.defaultBlockState())
        val run = found(world.searchTo(TestWorld.feet(0, 1, 0), TestWorld.feet(14, 1, 0)))
        assertNull(run.ticks.map { it.position }.firstOrNull(AABB(7.0, 0.9, 0.0, 8.0, 3.0, 1.0)::contains))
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
        val run = found(world.searchTo(TestWorld.feet(0, 1, 1), TestWorld.feet(19, 1, 1)))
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
        val run = found(world.searchTo(start, goal))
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
        val run = found(world.searchTo(start, goal))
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
    fun `a run catches twisting vines to survive a deep drop`() {
        val vine = Blocks.TWISTING_VINES_PLANT.defaultBlockState()
        val world = TestWorld()
            .fill(0, 12, -1, 3, 12, 1)
            .fill(6, 0, -1, 12, 0, 1)
            .fill(6, 1, 0, 6, 3, 0, vine)
        val start = TestWorld.feet(0, 13, 0)
        val goal = TestWorld.feet(11, 1, 0)
        val run = found(world.searchTo(start, goal))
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
        val run = found(world.searchTo(start, goal))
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
        val world = TestWorld().fill(0, 0, -1, 4, 0, 1).fill(2, 0, 1, 2, 2, 1, Blocks.PACKED_ICE.defaultBlockState())
        val terrain = world.terrain()
        val spots = Spots(terrain, Clearance(terrain, 1.25, canClimb = true, canSwim = true, ground = null), true, true)
        val besideWall = assertNotNull(spots.at(2, 1, 0))
        assertEquals(PlayerMotion.PLAIN_FRICTION, besideWall.launchFriction)
        assertFalse(besideWall.canIceBoost)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a player falls through a bush as in the game`() {
        val world = TestWorld().fill(0, 0, 0, 0, 0, 0).set(0, 1, 0, Blocks.SWEET_BERRY_BUSH.defaultBlockState())
        val motion = PlayerMotion(MotionGrid(world.terrain()))
        motion.reset(TestWorld.feet(0, 3, 0), PlayerMotion.RESTING, onGround = false)
        repeat(20) { motion.tick(0f, 0, 0, jump = false, sprint = false) }
        assertEquals(1.0, motion.y)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a player falls once the block under it is gone`() {
        val world = TestWorld().fill(0, 0, 0, 0, 2, 0)
        val terrain = world.terrain()
        val motion = PlayerMotion(MotionGrid(terrain))
        motion.reset(TestWorld.feet(0, 3, 0), PlayerMotion.RESTING, onGround = true)
        motion.tick(0f, 0, 0, jump = false, sprint = false)
        assertEquals(3.0, motion.y)
        world.set(0, 2, 0, TestWorld.AIR)
        terrain.invalidate(BlockPos(0, 2, 0), TestWorld.AIR)
        repeat(20) { motion.tick(0f, 0, 0, jump = false, sprint = false) }
        assertEquals(2.0, motion.y)
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @CsvSource("4, 0", "5, 0", "4, 1", "5, 1")
    fun `a run drops into a pool one block wide`(x: Int, z: Int) {
        val world = TestWorld().fill(0, 8, z, 2, 8, z).fill(x - 1, 0, z - 2, 11, 1, z + 2)
            .set(x, 1, z, Blocks.WATER.defaultBlockState())
        val run = found(world.searchTo(TestWorld.feet(0, 9, z), TestWorld.feet(10, 2, z)))
        assertTrue(run.ticks.any { it.position.y < 2.0 }, "Landed beside the water")
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @CsvSource("hay_block, 6, true", "honey_block, 6, true", "hay_block, 8, false", "stone, 6, false")
    fun `a run drops onto hay and honey as deep as it does not hurt`(name: String, depth: Int, isFound: Boolean) {
        val block = Blocks::class.java.getField(name.uppercase()).get(null) as Block
        val world = TestWorld().fill(0, depth, 0, 2, depth, 0)
            .fill(4, 0, -2, 8, 0, 2, block.defaultBlockState()).fill(9, 0, -2, 12, 0, 2)
        val outcome = world.searchTo(TestWorld.feet(0, depth + 1, 0), TestWorld.feet(11, 1, 0))
        assertEquals(isFound, outcome is Outcome.Found)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a run that may fall deep drops as deep into a pool`() {
        val world = TestWorld().fill(0, 16, 0, 2, 16, 0).fill(3, 0, -2, 9, 0, 2)
            .fill(3, 1, -2, 9, 1, 2, Blocks.WATER.defaultBlockState())
        val goal = NearDestination(TestWorld.feet(6, 1, 0), 0.6)
        found(world.searchRun(TestWorld.feet(0, 17, 0), goal, maxFall = 20))
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @ValueSource(strings = ["hay_block", "slime_block", "water"])
    fun `a run jumps over a gap onto a soft landing deeper than it may fall`(name: String) {
        val block = Blocks::class.java.getField(name.uppercase()).get(null) as Block
        val world = TestWorld().fill(-3, 5, 0, 2, 5, 0).fill(7, -1, -2, 11, -1, 2)
            .fill(7, 0, -2, 11, 0, 2, block.defaultBlockState()).fill(12, 0, -2, 15, 0, 2)
        found(world.searchTo(TestWorld.feet(-3, 6, 0), TestWorld.feet(14, 1, 0)))
    }
}
