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

package net.ccbluex.agent.pathfinder

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.level.LevelSnapshot
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.LevelBlocks
import net.minecraft.core.SectionPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer

private const val CHUNKS_AROUND = 2
private val sections by lazy { TestLevel(TestWorld()).palettedContainerFactory() }

/**
 * The block columns a search knows, from the lowest to before the highest.
 *
 * @agent claude-opus-5-6
 */
public data class Columns(
    val minX: Int = -29_999_984,
    val minZ: Int = -29_999_984,
    val maxX: Int = 29_999_984,
    val maxZ: Int = 29_999_984,
) {
    public fun contains(x: Int, z: Int): Boolean = x in minX until maxX && z in minZ until maxZ
}

/**
 * The blocks from [low] to [high] as the game would copy them, with air around, inside a world border at the edges
 * of [known].
 *
 * @agent claude-opus-5-6
 */
public fun LevelBlocks.snapshot(low: BlockPos, high: BlockPos, known: Columns = Columns()): LevelSnapshot {
    val copies = Long2ObjectOpenHashMap<PalettedContainer<BlockState>?>()
    val (firstY, lastY) = (minY shr 4) to (maxY shr 4)
    for (x in (low.x shr 4) - CHUNKS_AROUND..(high.x shr 4) + CHUNKS_AROUND) {
        for (z in (low.z shr 4) - CHUNKS_AROUND..(high.z shr 4) + CHUNKS_AROUND) {
            for (y in firstY..lastY) {
                val isNear = x in (low.x shr 4)..(high.x shr 4) && y in (low.y shr 4)..(high.y shr 4) &&
                    z in (low.z shr 4)..(high.z shr 4)
                copies.put(SectionPos.asLong(x, y, z), if (isNear) copy(x, y, z) else null)
            }
        }
    }
    return LevelSnapshot(
        minY, height, copies,
        known.minX.toDouble(), known.maxX.toDouble(), known.minZ.toDouble(), known.maxZ.toDouble(),
    )
}

/**
 * @agent claude-opus-5-6
 */
private fun LevelBlocks.copy(x: Int, y: Int, z: Int): PalettedContainer<BlockState>? {
    val section = LevelChunkSection(sections)
    for (cellY in 0..15) for (cellZ in 0..15) for (cellX in 0..15) {
        val pos = BlockPos((x shl 4) + cellX, (y shl 4) + cellY, (z shl 4) + cellZ)
        section.setBlockState(cellX, cellY, cellZ, getBlockState(pos).toMinecraft())
    }
    return if (section.hasOnlyAir()) null else section.states
}
