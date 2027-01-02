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

package net.ccbluex.agent.v26_4_1

import io.netty.buffer.Unpooled
import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.natives.BlockRegistry
import net.ccbluex.agent.natives.LevelSections
import net.ccbluex.agent.natives.PlacedShape
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.world.attribute.EnvironmentAttributes
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer

/**
 * A native world of this level's height, border and lava, still without blocks.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun Level.toNative(registry: BlockRegistry): LevelSections = LevelSections(registry, minY, height).also {
    it.setFastLava(environmentAttributes().getDimensionValue(EnvironmentAttributes.FAST_LAVA))
    it.setBorder(worldBorder.minX, worldBorder.minZ, worldBorder.maxX, worldBorder.maxZ)
}

/**
 * Copies every section of [chunk]. Call on the game thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun LevelSections.putChunk(chunk: ChunkAccess) {
    chunk.sections.forEachIndexed { index, section ->
        putSection(chunk.pos.x(), chunk.getSectionYFromSectionIndex(index), chunk.pos.z(), section)
    }
}

/**
 * Copies [section] to the section [x] [y] [z]. Call on the game thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun LevelSections.putSection(x: Int, y: Int, z: Int, section: LevelChunkSection) {
    if (section.hasOnlyAir()) putAir(x, y, z) else putStates(x, y, z, section.states)
}

/**
 * Copies [states] to the section [x] [y] [z].
 *
 * @agent claude-opus-5-6
 */
internal fun LevelSections.putStates(x: Int, y: Int, z: Int, states: PalettedContainer<BlockState>) {
    val data = FriendlyByteBuf(Unpooled.buffer(states.serializedSize))
    states.write(data)
    putPalette(x, y, z, data.array(), data.writerIndex(), placedShapes(SectionPos.of(x, y, z).origin(), states))
}

/**
 * Changes the block at [pos]; false when its section is not there.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun LevelSections.setBlock(pos: BlockPos, state: BlockState): Boolean {
    val shape = if (state.hasPlacedShape()) state.collisionShapeAt(pos).toNative() else null
    return setBlock(pos.x, pos.y, pos.z, Block.getId(state), shape)
}

/**
 * Whether the block collides and is moved about by its position, such as bamboo.
 *
 * @agent claude-opus-5-6
 */
private fun BlockState.hasPlacedShape(): Boolean =
    hasOffsetFunction() && !collisionShapeAt(BlockPos.ZERO).isEmpty

/**
 * @agent claude-opus-5-6
 */
private fun placedShapes(origin: BlockPos, states: PalettedContainer<BlockState>): List<PlacedShape> {
    if (!states.maybeHas(BlockState::hasPlacedShape)) return emptyList()
    return (0 until CELLS).mapNotNull { cell ->
        val (x, y, z) = Triple(cell and 15, cell shr 8, cell shr 4 and 15)
        val state = states.get(x, y, z)
        if (!state.hasPlacedShape()) return@mapNotNull null
        PlacedShape(cell, state.collisionShapeAt(origin.offset(x, y, z)).toNative())
    }
}

private const val CELLS = 4096
