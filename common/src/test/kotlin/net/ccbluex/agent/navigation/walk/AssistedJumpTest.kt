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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.course
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.pillar
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.pot
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.room
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.runCourse
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.JumpTargets
import net.ccbluex.agent.pathfinder.walk.Jumps
import net.ccbluex.agent.pathfinder.walk.LeapInput
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LadderBlock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * The Parkour assist driving a player who looks at the next block of a course and holds forward and sprint, simulated
 * as the game moves the player and ModuleParkour turns it.
 *
 * From LiquidBounce: [AssistedJumpTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/test/kotlin/net/ccbluex/liquidbounce/utils/navigation/AssistedJumpTest.kt#L47-L473)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class AssistedJumpTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `the next block of the course is jumped to rather than the floor below it`() {
        val world = TestWorld().fill(-8, -3, -8, 12, -3, 8)
        val course = course(world, BlockPos(0, 0, 0), BlockPos(3, 0, 0), BlockPos(6, 1, 0))
        world.fill(-3, 0, 0, -1, 0, 0)

        assertEquals(course, runCourse(world, TestWorld.feet(-3, 1, 0), course))
    }

    @Test
    fun `a block out of reach from the landing spot is jumped to from a run-up`() {
        val world = room(0)
        val course = course(
            world,
            BlockPos(3, 20, 7),
            BlockPos(3, 21, 10),
            BlockPos(7, 21, 10),
            BlockPos(7, 22, 7),
            BlockPos(7, 22, 5),
            BlockPos(9, 23, 2),
            BlockPos(10, 23, 6),
        )
        world.set(3, 19, 4, TestWorld.STONE)

        assertEquals(course, runCourse(world, TestWorld.feet(3, 20, 4), course))
    }

    @Test
    fun `the player turns where the jump was simulated to aim`() {
        val world = room(90).set(99, 22, 8, TestWorld.STONE)
        val course = course(world, BlockPos(94, 19, 9), BlockPos(97, 20, 9), BlockPos(99, 20, 5), BlockPos(96, 21, 3))

        assertEquals(course, runCourse(world, TestWorld.feet(92, 19, 9), course))
    }

    @Test
    fun `a landing on slime with no jump from the landing spot settles instead of hopping off`() {
        val slime = Blocks.SLIME_BLOCK.defaultBlockState()
        val carpet = Blocks.MOSS_CARPET.defaultBlockState()
        val world = TestWorld().fill(7, 11, 24, 9, 11, 24).fill(8, 11, 23, 8, 11, 25)
            .fill(7, 11, 18, 9, 11, 20, slime).fill(7, 12, 18, 9, 12, 20, carpet)
            .fill(3, 12, 13, 5, 12, 15, slime).fill(3, 13, 13, 5, 13, 15, carpet)
        val course = listOf(BlockPos(8, 11, 24), BlockPos(8, 12, 19), BlockPos(4, 13, 14))
        var last: PlayerMotion? = null

        val stood = runCourse(world, TestWorld.feet(8, 12, 24), course, platform = 1) { last = it }
        val state = checkNotNull(last) { "the run ended" }
        assertEquals(course.take(2), stood.take(2))
        assertTrue(state.onGround && state.deltaY <= 0.0 && state.y > 12.0, "settled, at ${state.position}")
    }

    @Test
    fun `a bounce goes on to the next block rather than back onto the slime it came off`() {
        val slime = Blocks.SLIME_BLOCK.defaultBlockState()
        val ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.EAST.toMinecraft())
        val world = TestWorld().fill(12, 106, 28, 15, 106, 28).fill(5, 101, 27, 7, 101, 29, slime)
            .set(2, 105, 28, TestWorld.STONE).set(3, 105, 28, ladder)
        val course = listOf(BlockPos(12, 106, 28), BlockPos(6, 101, 28), BlockPos(2, 105, 28))

        assertEquals(course, runCourse(world, TestWorld.feet(14, 107, 28), course, platform = 1))
    }

    @Test
    fun `a fall onto slime bounces up to a block higher than a jump reaches`() {
        val world = TestWorld().fill(-3, 6, 0, -1, 6, 0)
        val course = course(world, BlockPos(0, 6, 0), BlockPos(4, 0, 0), BlockPos(8, 3, 0))
        world.set(4, 0, 0, Blocks.SLIME_BLOCK.defaultBlockState())

        assertEquals(course, runCourse(world, TestWorld.feet(-2, 7, 0), course))
    }

    @Test
    fun `a fall onto a bed bounces up to a block higher than a jump reaches`() {
        val world = TestWorld().fill(-3, 8, 0, -1, 8, 0).set(4, 8, 1, TestWorld.STONE)
        val course = course(world, BlockPos(0, 8, 0), BlockPos(4, 0, 0), BlockPos(8, 2, 0))
        world.set(4, 0, 0, Blocks.BED.red().defaultBlockState())

        assertEquals(course, runCourse(world, TestWorld.feet(-2, 9, 0), course))
    }

    @Test
    fun `a run off a bed onto the floor beside it jumps from the edge of the floor`() {
        val world = TestWorld().fill(22, 90, 844, 24, 90, 846, Blocks.QUARTZ_BLOCK.defaultBlockState())
            .fill(23, 91, 845, 24, 91, 845, Blocks.BED.white().defaultBlockState())
            .fill(18, 90, 849, 18, 90, 850, Blocks.BED.orange().defaultBlockState())
        val course = listOf(BlockPos(23, 91, 845), BlockPos(18, 90, 849))

        assertEquals(course, runCourse(world, Vec3(23.5, 91.5625, 845.5), course))
    }

    @Test
    fun `a chain of single slime blocks is jumped along on every bounce`() {
        val slime = Blocks.SLIME_BLOCK.defaultBlockState()
        val world = TestWorld().fill(16, 9, -44, 22, 9, -40).fill(16, 9, -66, 22, 9, -62)
            .set(19, 9, -48, slime).set(19, 9, -53, slime).set(19, 9, -57, slime)
        val course = listOf(
            BlockPos(19, 9, -42),
            BlockPos(19, 9, -48),
            BlockPos(19, 9, -53),
            BlockPos(19, 9, -57),
            BlockPos(19, 9, -63),
        )

        assertEquals(course, runCourse(world, TestWorld.feet(19, 10, -41), course, platform = 1))
    }

    @Test
    fun `a slab on slime far below is no landing`() {
        val world = TestWorld().fill(-3, 8, 0, -1, 8, 0)
            .fill(2, 0, -1, 4, 0, 1, Blocks.SLIME_BLOCK.defaultBlockState())
            .fill(2, 1, -1, 4, 1, 1, Blocks.STONE_SLAB.defaultBlockState())
        val course = course(world, BlockPos(0, 8, 0), BlockPos(5, 8, 0))

        assertEquals(course, runCourse(world, TestWorld.feet(-2, 9, 0), course))
    }

    @Test
    fun `a jump past a pot on the straight line takes off beside it`() {
        val world = TestWorld()
        val course = listOf(pillar(world, 0, 10, 0), pillar(world, -4, 9, -1))
        pot(world, -2, 11, 0)

        assertEquals(course, runCourse(world, Vec3(0.5, 11.0625, 0.5), course))
    }

    @Test
    fun `a jump between two pots takes off from the edge in line with the gap`() {
        val world = TestWorld()
        val course = listOf(pillar(world, 0, 10, 0), pillar(world, 1, 9, -4))
        pot(world, 0, 11, -2)
        pot(world, 2, 11, -2)

        assertEquals(course, runCourse(world, Vec3(0.5, 11.0625, 0.5), course))
    }

    @Test
    fun `a post right beside the block jumped from is jumped past`() {
        val world = TestWorld()
        val course = listOf(pillar(world, 0, 10, 0), pillar(world, -4, 10, -1))
        pot(world, -1, 12, 0)

        assertEquals(course, runCourse(world, Vec3(0.5, 11.0625, 0.5), course))
    }

    @Test
    fun `a block behind a wall seen end on is no jump around a post`() {
        val air = Blocks.AIR.defaultBlockState()
        val world = TestWorld().fill(44, 18, 111, 56, 26, 121).fill(44, 19, 112, 56, 26, 120, air)
            .fill(51, 19, 112, 51, 26, 120).fill(51, 25, 118, 51, 26, 118, air).set(50, 23, 115, TestWorld.STONE)
        val course = listOf(BlockPos(51, 24, 118), BlockPos(50, 18, 117))

        assertEquals(course, runCourse(world, TestWorld.feet(51, 25, 118), course))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a small player beside the block it jumps to has not landed`() {
        val world = TestWorld().fill(-3, 0, 0, 0, 0, 0)
        val course = course(world, BlockPos(3, 0, 0))
        val landed = listOf(1f, 0.5f).map { scale ->
            val abilities = walkAbilities(canParkour = true, motion = MotionTraits.DEFAULT.copy(scale = scale))
            val state = PlayerMotion(world.terrain(), abilities.motion)
            state.reset(TestWorld.feet(0, 1, 0), PlayerMotion.RESTING, onGround = true)
            val assisted = AssistedJump()
            val jumps = Jumps(world.terrain(), abilities, holdsYRot = true)
            val keys = LeapInput(1, 0, jump = false, sprint = true)
            assisted.tick(state, -90f, -90f, keys, ASSISTED_MAX_ANGLE, jumps, JumpTargets(world.terrain()))
            val landing = assertNotNull(assisted.target, "scale $scale")
            assertEquals(course.single().above(), landing.pos)
            landing.isLanded(Vec3(4.2, 1.0, 0.5), onGround = true)
        }
        assertEquals(listOf(true, false), landed)
    }
}
