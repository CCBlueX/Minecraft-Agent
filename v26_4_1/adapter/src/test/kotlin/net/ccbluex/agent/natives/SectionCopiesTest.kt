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

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.level.SectionCopies
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.Input
import net.minecraft.core.SectionPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.test.assertEquals

/**
 * @agent claude-opus-5-6
 */
class SectionCopiesTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val level = TestLevel(TestWorld())
    private val copies = SectionCopies(level.minY, level.height)
    private val floor = section()
    private val around = listOf(0 to null, 2 to null)

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    @Test
    fun `follows the sections that changed`() {
        assertEquals(true, stands(around + (1 to floor)))
        assertEquals(false, stands(around + (1 to null)))
        assertEquals(true, stands(around + (1 to section())))
    }

    @Test
    fun `forgets a column that is not there any more`() {
        assertEquals(true, stands(around + (1 to floor)))
        assertEquals(false, stands(around))
        assertEquals(true, stands(around + (1 to floor)))
    }

    @Test
    fun `keeps what another search reads`() {
        region(around + (1 to floor)).use { before ->
            assertEquals(false, stands(around + (1 to null)))
            assertEquals(true, stands(before))
        }
    }

    @Test
    fun `keeps a region of any size and drops what lies outside`() {
        val (near, far) = List(1100) { it to floor } to List(1100) { it + 2000 to floor }
        region(near).close()
        region(near) { world -> assertEquals(true, near.all { (x) -> world.getBlock(x * 16, 0, 0) != null }) }.close()
        region(far).close()
        region(far) { world ->
            assertEquals(true, far.all { (x) -> world.getBlock(x * 16, 0, 0) != null })
            assertEquals(true, near.all { (x) -> world.getBlock(x * 16, 0, 0) == null })
        }.close()
    }

    @Test
    fun `gives the memory back when closed`() {
        val worlds = ArrayList<LevelSections>()
        region(around + (1 to floor)) { worlds += it }.use { before ->
            copies.close()
            assertEquals(true, stands(before))
        }
        region(around + (1 to floor)) { worlds += it }.use { late -> assertEquals(true, stands(late)) }
        assertEquals(2, worlds.distinct().size)
        assertEquals(listOf(null, null), worlds.map { it.getBlock(16, 0, 0) })
    }

    private fun section(): PalettedContainer<BlockState> =
        LevelChunkSection(level.palettedContainerFactory()).apply {
            for (x in 0..15) for (z in 0..15) setBlockState(x, 0, z, Blocks.STONE.defaultBlockState())
        }.states

    private fun region(
        sections: List<Pair<Int, PalettedContainer<BlockState>?>>,
        look: (LevelSections) -> Unit = {},
    ): LevelRegion {
        val at = Long2ObjectOpenHashMap<PalettedContainer<BlockState>?>()
        for ((x, states) in sections) at.put(SectionPos.asLong(x, 0, 0), states)
        return copies.region(at, look)
    }

    private fun stands(sections: List<Pair<Int, PalettedContainer<BlockState>?>>): Boolean =
        region(sections).use(::stands)

    private fun stands(region: LevelRegion): Boolean {
        val player = PlayerState().apply { pos = Vec3(24.0, 1.0, 8.0) }
        region.tick(player, MotionTraits.DEFAULT, List(3) { PlayerInput(Input.EMPTY, 0f) })
        return player.pos.y == 1.0
    }
}
