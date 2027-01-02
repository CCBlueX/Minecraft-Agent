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
package net.ccbluex.agent.natives

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.v26_4_1.nativeRegistry
import net.ccbluex.agent.v26_4_1.putSection
import net.ccbluex.agent.v26_4_1.setBlock
import net.ccbluex.agent.v26_4_1.toNative
import net.ccbluex.agent.world.Input
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.io.path.Path
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.core.BlockPos as McBlockPos

/**
 * The blocks the library gives back are those the game put there.
 *
 * @agent claude-opus-5-6
 */
class NativeWorldTest {

    companion object {
        private const val CELLS = 4096

        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val registry by lazy { nativeRegistry() }
        private val states by lazy { Block.BLOCK_STATE_REGISTRY.toList() }
    }

    private val level = TestLevel(TestWorld())

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    @Test
    fun `gives back every block state`() {
        level.toNative(registry).use { world ->
            states.chunked(CELLS).forEachIndexed { index, some ->
                val section = section { some.getOrElse(it) { Blocks.AIR.defaultBlockState() } }
                world.putSection(index, 0, 0, section)
                assertSame(section, world, index)
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 16, 17, 33, 100, 200, 256, 257, 1000])
    fun `reads a palette of any size`(size: Int) {
        val random = Random(size)
        val palette = states.shuffled(random).take(size)
        level.toNative(registry).use { world ->
            val section = section { palette[if (it < size) it else random.nextInt(size)] }
            world.putSection(0, 0, 0, section)
            assertSame(section, world, 0)
        }
    }

    @Test
    fun `takes a state the game does not have for air`() {
        val stone = Block.getId(Blocks.STONE.defaultBlockState())
        level.toNative(registry).use { world ->
            val states = CharArray(CELLS) { if (it % 2 == 0) Char(stone) else Char(states.size + it) }
            world.putStates(0, 0, 0, states, emptyList())
            assertEquals(listOf(stone, 0, stone, 0), (0..3).map { world.getBlock(it, 0, 0) })
            assertFailsWith<IllegalArgumentException> { world.setBlock(0, 0, 0, (1 shl 16) + stone) }
        }
    }

    @Test
    fun `changes a block only in a section it knows`() {
        val stone = Blocks.STONE.defaultBlockState()
        level.toNative(registry).use { world ->
            world.putAir(0, 0, 0)
            assertTrue(world.setBlock(McBlockPos(3, 4, 5), stone))
            assertEquals(Block.getId(stone), world.getBlock(3, 4, 5))
            assertFalse(world.setBlock(McBlockPos(16, 4, 5), stone))
            assertNull(world.getBlock(16, 4, 5))
            world.removeColumn(0, 0)
            assertNull(world.getBlock(3, 4, 5))
        }
    }

    @Test
    fun `keeps a region as it was`() {
        val stone = Blocks.STONE.defaultBlockState()
        level.toNative(registry).use { world ->
            world.putAir(0, 0, 0)
            world.region(BlockPos(0, 0, 0), BlockPos(15, 15, 15)).use { region ->
                for (x in 0..15) for (z in 0..15) world.setBlock(McBlockPos(x, 0, z), stone)
                val player = NativePlayer().apply { pos = Vec3(8.0, 1.0, 8.0) }
                region.tick(player, MotionTraits.DEFAULT, List(2) { NativeInput(Input.EMPTY, 0f) })
                assertTrue(player.pos.y < 1.0)
            }
        }
    }

    @Test
    fun `gives back every tick of a path`() {
        level.toNative(registry).use { world ->
            world.putAir(0, 0, 0)
            world.region(BlockPos(0, 0, 0), BlockPos(15, 15, 15)).use { region ->
                val player = NativePlayer().apply { pos = Vec3(8.0, 12.0, 8.0) }
                val path = region.path(player, MotionTraits.DEFAULT, List(3) { NativeInput(Input.EMPTY, 0f) })
                assertEquals(listOf(true, true), path.zipWithNext { before, after -> after.pos.y < before.pos.y })
                assertEquals(player.pos, path.last().pos)
            }
        }
    }

    @Test
    fun `says what is wrong with a section`() {
        level.toNative(registry).use { world ->
            val error = assertFailsWith<NativeException> {
                world.putPalette(0, 0, 0, byteArrayOf(1, 2, 3), 3, emptyList())
            }
            assertTrue(error.message.orEmpty().isNotEmpty())
            assertNull(world.getBlock(0, 0, 0))
        }
    }

    private fun section(state: (Int) -> BlockState): LevelChunkSection =
        LevelChunkSection(level.palettedContainerFactory()).apply {
            for (cell in 0 until CELLS) setBlockState(cell and 15, cell shr 8, cell shr 4 and 15, state(cell))
        }

    private fun assertSame(section: LevelChunkSection, world: NativeWorld, x: Int) {
        for (cell in 0 until CELLS) {
            val (cellX, y, z) = Triple(cell and 15, cell shr 8, cell shr 4 and 15)
            val state = section.getBlockState(cellX, y, z)
            assertEquals(Block.getId(state), world.getBlock(x * 16 + cellX, y, z), "$state")
        }
    }
}
