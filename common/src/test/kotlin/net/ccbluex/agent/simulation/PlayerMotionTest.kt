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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.EmptyBlockGetter
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.BubbleColumnBlock
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.TrapDoorBlock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.SplittableRandom

/**
 * [PlayerMotion] on slime and beds, held against Entity.move, Entity.restituteMovementAfterCollisions, Block.fallOn and
 * SlimeBlock worked through by hand.
 *
 * From LiquidBounce: [PlayerMotionTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/test/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotionTest.kt#L34-L140)
 *
 * @agent claude-opus-5-5
 */
class PlayerMotionTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val AIR = Blocks.AIR.defaultBlockState().toAgent()
        private val SLIME = Blocks.SLIME_BLOCK.defaultBlockState().toAgent()
        private val BED = Blocks.BED.red().defaultBlockState().toAgent()
        private val BLOCKS = listOf(
            Blocks.STONE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS, Blocks.OAK_FENCE, Blocks.OAK_LEAVES, Blocks.PACKED_ICE,
            Blocks.BLUE_ICE, Blocks.SLIME_BLOCK, Blocks.SOUL_SAND, Blocks.MOSS_CARPET, Blocks.SNOW, Blocks.LANTERN,
            Blocks.COBBLESTONE_WALL, Blocks.DIRT_PATH,
        ).map { it.defaultBlockState().toAgent() } + BED
        private const val BOUNCE_TICKS = 60
        private const val WALK_TICKS = 40
    }

    /**
     * A slime floor at y 0, so the feet rest at y 1.
     */
    private fun slime() = Grid().fill(-20, 0, -20, 20, 0, 20, SLIME)

    /**
     * A stone floor at y 0 with a bed on it, so the feet rest at y 1.5625 on the bed.
     */
    private fun bed() = Grid.flat().set(0, 1, 0, BED)

    /**
     * Drops the player from rest at [height] and returns the highest the feet get after the first landing.
     */
    private fun bounceHeight(grid: Grid, height: Double, sneak: Boolean = false): Double {
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, height, 0.5), Vec3.ZERO, onGround = false)
        var landed = false
        var peak = 0.0
        repeat(BOUNCE_TICKS) {
            motion.tick(0f, 0, 0, jump = false, sprint = false, sneak = sneak)
            landed = landed || motion.onGround
            if (landed) {
                peak = maxOf(peak, motion.y)
            }
        }
        return peak
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @CsvSource("5, true", "15, false")
    fun `a player goes on sprinting along a wall it only grazes`(angle: Float, isSprinting: Boolean) {
        val motion = PlayerMotion(TestWorld().fill(0, 0, 0, 20, 0, 0).fill(0, 1, 1, 20, 2, 1).terrain())
        motion.reset(Vec3(0.5, 1.0, 0.7), PlayerMotion.RESTING, onGround = true)
        repeat(WALK_TICKS) { motion.tick(angle - 90f, 1, 0, jump = false, sprint = true) }
        assertEquals(isSprinting, motion.isSprinting)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a wall hit in the last tick stops the sprint`() {
        val world = TestWorld()
        val player = TestLevel(world).player(Vec3(0.5, 1.0, 0.5), 0f)
        player.isSprinting = true
        player.horizontalCollision = true
        val motion = PlayerMotion(world.terrain())
        motion.reset(player.toAgent())
        motion.tick(0f, 1, 0, jump = false, sprint = true)
        assertFalse(motion.isSprinting)
    }

    /**
     * Random keys and turns over a floor of many blocks, sprinting with every other [seed], each tick held against the
     * game's own movement.
     *
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @ValueSource(longs = [1, 2, 3, 4, 5, 6, 7, 8])
    fun `a player moves to the bit as the game moves it`(seed: Long) {
        val random = SplittableRandom(seed)
        val world = TestWorld().fill(-30, 0, -30, 30, 0, 30)
        repeat(500) {
            val state = BLOCKS[random.nextInt(BLOCKS.size)]
            world.set(random.nextInt(-30, 31), random.nextInt(0, 4), random.nextInt(-30, 31), state)
        }
        world.fill(0, 1, 0, 0, 5, 0, AIR)
        val player = TestLevel(world).player(TestWorld.feet(0, 1, 0))
        player.deltaMovement = PlayerMotion.RESTING.toMinecraft()
        val game = SimulatedPlayer.fromPlayer(player, SimulatedInput(Input.EMPTY), continuesTick = false)
        val motion = PlayerMotion(world.terrain()).also { it.reset(player.toAgent()) }

        val sprint = seed % 2 == 0L
        var yRot = 0f
        var keys = Keys(random, sprint)
        repeat(400) { tick ->
            if (random.nextInt(6) == 0) keys = Keys(random, sprint)
            yRot += random.nextDouble(-40.0, 40.0).toFloat()
            game.yRot = yRot
            game.input = SimulatedInput(keys.input)
            game.tick()
            motion.tick(yRot, keys.forward, keys.strafe, keys.jump, keys.sprint, keys.sneak)
            assertEquals(game.position().toAgent(), motion.position, "tick $tick, ${keys.input}")
            val drift = motion.deltaMovement.distanceTo(game.deltaMovement.toAgent())
            assertEquals(0.0, drift, "motion in tick $tick, ${keys.input}")
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    private class Keys(random: SplittableRandom, val sprint: Boolean) {
        val forward = if (random.nextInt(4) == 0) random.nextInt(-1, 2) else 1
        val strafe = random.nextInt(-1, 2)
        val jump = random.nextBoolean()
        val sneak = random.nextInt(8) == 0
        val input = Input(
            forward = forward > 0, backward = forward < 0, left = strafe > 0, right = strafe < 0,
            jump = jump, shift = sneak, sprint = sprint,
        )
    }

    @Test
    fun `a fall onto slime bounces back up`() {
        // 17 ticks of falling end 0.5 into the 18th; the rebound gets 0.98 drag for the part of it moved that tick.
        assertEquals(7.5065, bounceHeight(slime(), 11.0), 1.0E-3)
        assertEquals(5.2417, bounceHeight(slime(), 7.0), 1.0E-3)
    }

    @Test
    fun `sneaking onto slime does not bounce`() {
        assertEquals(1.0, bounceHeight(slime(), 11.0, sneak = true), 1.0E-9)
    }

    @Test
    fun `a fall onto a bed bounces back three quarters of the speed`() {
        // Entity.getOnPosLegacy, 0.2 below the feet at 1.5625, is the bed itself and not the floor under it.
        assertEquals(5.1062, bounceHeight(bed(), 11.0), 1.0E-3)
        assertEquals(3.7540, bounceHeight(bed(), 7.0), 1.0E-3)
    }

    @Test
    fun `sneaking onto a bed does not bounce`() {
        assertEquals(1.5625, bounceHeight(bed(), 11.0, sneak = true), 1.0E-9)
    }

    @Test
    fun `a fall onto carpet on slime bounces as onto the slime`() {
        val grid = slime().fill(-20, 1, -20, 20, 1, 20, Blocks.CARPET.red().defaultBlockState().toAgent())
        assertEquals(7.5364, bounceHeight(grid, 11.0), 1.0E-3)
    }

    @Test
    fun `a fall onto a bed hurts half`() {
        val motion = PlayerMotion(bed())
        motion.reset(Vec3(0.5, 11.0, 0.5), Vec3.ZERO, onGround = false)
        while (!motion.onGround) {
            motion.tick(0f, 0, 0, jump = false, sprint = false)
        }

        assertEquals((11.0 - 1.5625) / 2, motion.landingFall, 1.0E-9)
    }

    @Test
    fun `a fall onto slime does not hurt`() {
        val onSlime = PlayerMotion(slime())
        onSlime.reset(Vec3(0.5, 11.0, 0.5), Vec3.ZERO, onGround = false)
        val onStone = PlayerMotion(Grid.flat())
        onStone.reset(Vec3(0.5, 11.0, 0.5), Vec3.ZERO, onGround = false)
        while (!onSlime.onGround || !onStone.onGround) {
            if (!onSlime.onGround) onSlime.tick(0f, 0, 0, jump = false, sprint = false)
            if (!onStone.onGround) onStone.tick(0f, 0, 0, jump = false, sprint = false)
        }

        assertEquals(0.0, onSlime.landingFall)
        assertEquals(10.0, onStone.landingFall, 1.0E-9)
    }

    @Test
    fun `walking on slime is slowed after gravity pulls the feet down`() {
        // SlimeBlock.stepOn scales by 0.4 + |motionY| * 0.2, and motionY is the -0.0784 of standing after the move.
        val motion = PlayerMotion(slime())
        motion.reset(Vec3(0.5, 1.0, 0.5), PlayerMotion.RESTING, onGround = true)
        repeat(WALK_TICKS) {
            motion.tick(0f, 1, 0, jump = false, sprint = false)
        }
        val from = motion.z
        motion.tick(0f, 1, 0, jump = false, sprint = false)

        val accelerate = 0.98 * 0.1 * 0.21600002f / (0.8f * 0.8f * 0.8f)
        val keep = 0.8f * 0.91f * (0.4 + 0.0784 * 0.2)
        assertEquals(accelerate / (1 - keep), motion.z - from, 1.0E-5)
        assertTrue(motion.onGround)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `diagonal sprinting accelerates faster than straight sprinting`() {
        val straight = PlayerMotion(Grid.flat())
        val diagonal = PlayerMotion(Grid.flat())
        straight.reset(Vec3(0.5, 1.0, 0.5), PlayerMotion.RESTING, onGround = true)
        diagonal.reset(Vec3(0.5, 1.0, 0.5), PlayerMotion.RESTING, onGround = true)
        straight.tick(0f, 1, 0, jump = false, sprint = true)
        diagonal.tick(45f, 1, 1, jump = false, sprint = true)
        assertTrue(diagonal.horizontalSpeed > straight.horizontalSpeed)
        assertEquals(0.0, diagonal.deltaX, 1.0E-4)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `climbing a ladder caps horizontal speed and rises when jumping or pressing the wall`() {
        val ladder = Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
            .toAgent()
        val grid = Grid.flat()
            .fill(1, 1, 0, 1, 6, 0, Blocks.STONE.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 6, 0, ladder)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 1.0, 0.5), Vec3(0.4, 0.0, 0.0), onGround = false)
        assertTrue(motion.isOnClimbable)

        motion.tick(-90f, 1, 0, jump = true, sprint = true)
        assertTrue(motion.x - 0.5 <= CLIMB_MAX_SPEED + 1.0E-6)
        assertEquals((CLIMB_UP_SPEED - 0.08) * 0.98, motion.deltaY, 1.0E-6)
        repeat(30) { motion.tick(-90f, 1, 0, jump = true, sprint = false) }
        assertTrue(motion.y > 4.0, "Expected climb above y=4, got ${motion.y}")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `sneaking inside a ladder halts sliding and resets fall distance`() {
        val ladder = Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
            .toAgent()
        val grid = Grid.flat()
            .fill(1, 1, 0, 1, 10, 0, Blocks.STONE.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 10, 0, ladder)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 9.5, 0.5), Vec3(0.0, -0.5, 0.0), onGround = false)
        val startY = motion.y
        repeat(10) { motion.tick(-90f, 0, 0, jump = false, sprint = false, sneak = true) }
        assertEquals(startY, motion.y, 1.0E-6)
        assertEquals(0.0, motion.landingFall, 1.0E-6)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `open trapdoor above a matching ladder is climbable`() {
        val ladder = Blocks.LADDER.defaultBlockState()
            .setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
            .toAgent()
        val matchingTrapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState()
            .setValue(TrapDoorBlock.FACING, Direction.WEST.toMinecraft())
            .setValue(TrapDoorBlock.OPEN, true)
            .toAgent()
        val wrongTrapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState()
            .setValue(TrapDoorBlock.FACING, Direction.NORTH.toMinecraft())
            .setValue(TrapDoorBlock.OPEN, true)
            .toAgent()
        val grid = Grid.flat()
            .set(0, 1, 0, ladder)
            .set(0, 2, 0, matchingTrapdoor)
            .set(2, 1, 0, ladder)
            .set(2, 2, 0, wrongTrapdoor)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 2.2, 0.5), Vec3.ZERO, onGround = false)
        assertTrue(motion.isOnClimbable)
        motion.reset(Vec3(2.5, 2.2, 0.5), Vec3.ZERO, onGround = false)
        assertFalse(motion.isOnClimbable)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `falling fast through a vine resets fall distance before landing`() {
        val vine = Blocks.VINE.defaultBlockState().toAgent()
        val grid = Grid.flat().set(0, 3, 0, vine)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 14.0, 0.5), Vec3.ZERO, onGround = false)
        while (!motion.onGround) {
            motion.tick(0f, 0, 0, jump = false, sprint = false)
        }
        assertTrue(motion.landingFall < 4.0, "Expected vine fall reset, got landingFall=${motion.landingFall}")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `falling into water resets fall distance and slows descent`() {
        val water = Blocks.WATER.defaultBlockState().toAgent()
        val grid = Grid.flat().fill(-1, 1, -1, 1, 2, 1, water)
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(0.5, 16.0, 0.5), Vec3.ZERO, onGround = false)
        while (!motion.onGround) {
            motion.tick(0f, 0, 0, jump = false, sprint = false)
        }
        assertTrue(motion.isInWater, "Expected player to end in water")
        assertEquals(0.0, motion.landingFall, 1.0E-6)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `upward and downward bubble columns push vertically in opposite directions`() {
        val upColumn = Blocks.BUBBLE_COLUMN.defaultBlockState()
            .setValue(BubbleColumnBlock.DRAG_DOWN, false).toAgent()
        val downColumn = Blocks.BUBBLE_COLUMN.defaultBlockState()
            .setValue(BubbleColumnBlock.DRAG_DOWN, true).toAgent()
        val upGrid = Grid.flat()
            .set(0, 0, 0, Blocks.SOUL_SAND.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 6, 0, upColumn)
        val downGrid = Grid.flat()
            .set(0, 0, 0, Blocks.MAGMA_BLOCK.defaultBlockState().toAgent())
            .fill(0, 1, 0, 0, 6, 0, downColumn)
        val rising = PlayerMotion(upGrid).apply { reset(Vec3(0.5, 1.5, 0.5), Vec3.ZERO, onGround = false) }
        val sinking = PlayerMotion(downGrid).apply { reset(Vec3(0.5, 5.5, 0.5), Vec3.ZERO, onGround = false) }
        repeat(15) {
            rising.tick(0f, 0, 0, jump = false, sprint = false)
            sinking.tick(0f, 0, 0, jump = false, sprint = false)
        }
        assertTrue(rising.y > 5.5, "Expected upward bubble column to lift player, y=${rising.y}")
        assertTrue(sinking.y < 2.5, "Expected downward bubble column to pull player down, y=${sinking.y}")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `flowing water current pushes a resting player downstream`() {
        val grid = Grid.flat()
        for (level in 0..5) {
            val state = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, level).toAgent()
            grid.set(level, 1, 0, state)
        }
        val motion = PlayerMotion(grid)
        motion.reset(Vec3(2.5, 1.0, 0.5), Vec3.ZERO, onGround = true)
        repeat(20) { motion.tick(0f, 0, 0, jump = false, sprint = false) }
        assertTrue(motion.x > 2.7, "Expected flowing water push in +x, x=${motion.x}")
    }

    /**
     * Blocks set by hand, air everywhere else, with the shapes the blocks have on their own.
     *
     * @agent claude-opus-5-5
     */
    private class Grid : BlockGrid {

        private val blocks = HashMap<BlockPos, BlockState>()

        fun fill(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, state: BlockState) = apply {
            for (pos in BlockPos.betweenClosed(BlockPos(x1, y1, z1), BlockPos(x2, y2, z2))) {
                blocks[pos.immutable()] = state
            }
        }

        fun set(x: Int, y: Int, z: Int, state: BlockState) = fill(x, y, z, x, y, z, state)

        override fun state(x: Int, y: Int, z: Int): BlockState =
            blocks[BlockPos(x, y, z)] ?: AIR

        override fun shape(x: Int, y: Int, z: Int): VoxelShape =
            state(x, y, z).getCollisionShape(EmptyBlockGetter, BlockPos(x, y, z))

        companion object {
            /**
             * A stone floor at y 0 from -40 to 40, so the feet stand at y 1.
             */
            fun flat() = Grid().fill(-40, 0, -40, 40, 0, 40, Blocks.STONE.defaultBlockState().toAgent())
        }
    }
}
