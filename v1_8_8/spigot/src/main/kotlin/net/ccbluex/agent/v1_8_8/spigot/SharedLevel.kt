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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.natives.BlockRegistry
import net.ccbluex.agent.natives.LevelSections
import net.ccbluex.agent.natives.PlacedShape
import net.minecraft.server.v1_8_R3.BlockPosition
import net.minecraft.server.v1_8_R3.Chunk
import net.minecraft.server.v1_8_R3.World

/**
 * A native world of this world's height and border, still without blocks.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun World.toNative(registry: BlockRegistry): LevelSections =
    LevelSections(registry, minY = 0, height = LevelView.WORLD_HEIGHT).also {
        it.setBorder(worldBorder.b(), worldBorder.c(), worldBorder.d(), worldBorder.e())
    }

/**
 * Copies every section of [chunk]. Call on the server thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun LevelSections.putChunk(chunk: Chunk) {
    for (y in chunk.sections.indices) putSection(chunk, y)
}

/**
 * Copies the section [y] of [chunk]. Call on the server thread.
 *
 * @agent claude-opus-5-6
 */
internal fun LevelSections.putSection(chunk: Chunk, y: Int): Unit = copySection(chunk, y)(this)

/**
 * Copies the section [y] of [chunk] for a world that gets it on any thread. Call on the server thread.
 *
 * @agent claude-opus-5-6
 */
internal fun copySection(chunk: Chunk, y: Int): (LevelSections) -> Unit {
    val section = chunk.sections[y]
    val (x, z) = chunk.locX to chunk.locZ
    if (section == null || section.a()) return { it.putAir(x, y, z) }
    val ids = section.idArray.clone()
    val shapes = placedShapes(chunk, y, ids)
    return { it.putStates(x, y, z, ids, shapes) }
}

/**
 * Changes the block at [pos] to the one in [world] now; false when its section is not there. Call on the server thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun LevelSections.setBlock(world: World, pos: BlockPosition): Boolean {
    val state = GameTypes.state(world.getType(pos))
    val shape = if (state.fixedShape == null) state.shapeAt(world, pos.x, pos.y, pos.z).toNative() else null
    return setBlock(pos.x, pos.y, pos.z, state.stateId, shape)
}

/**
 * @agent claude-opus-5-6
 */
private fun placedShapes(chunk: Chunk, sectionY: Int, ids: CharArray): List<PlacedShape> =
    ids.indices.mapNotNull { cell ->
        val state = GameTypes.state(ids[cell].code)
        if (state.isAir || state.fixedShape != null) return@mapNotNull null
        val (x, y, z) = Triple(cell and 15, cell shr 8, cell shr 4 and 15)
        val shape = state.shapeAt(
            chunk.world, (chunk.locX shl 4) + x, (sectionY shl 4) + y, (chunk.locZ shl 4) + z,
        )
        if (shape.isEmpty) null else PlacedShape(cell, shape.toNative())
    }
