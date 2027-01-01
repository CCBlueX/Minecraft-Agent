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

package net.ccbluex.agent.pathfinder.level

import it.unimi.dsi.fastutil.longs.Long2ObjectMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.natives.NativeRegion
import net.ccbluex.agent.natives.NativeRegistry
import net.ccbluex.agent.natives.NativeWorld
import net.ccbluex.agent.v26_4_1.NativeBlocks
import net.ccbluex.agent.v26_4_1.putStates
import net.minecraft.core.SectionPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.level.levelgen.structure.BoundingBox
import java.lang.foreign.Arena
import net.minecraft.core.BlockPos as McBlockPos

/**
 * The section copies of a level in native memory, kept between searches: only what changed is copied again.
 *
 * @agent claude-opus-5-6
 */
internal class NativeCopies(private val minY: Int, private val height: Int) : AutoCloseable {

    private val copied = Long2ObjectOpenHashMap<PalettedContainer<BlockState>?>()
    private var registry: NativeRegistry? = null
    private var world: NativeWorld? = null
    private var isClosed = false

    /**
     * The region around [sections]; a section missing in it is unknown.
     */
    @Synchronized
    fun region(
        sections: Long2ObjectMap<PalettedContainer<BlockState>?>,
        setBorder: (NativeWorld) -> Unit,
    ): NativeRegion = try {
        copy(sections, setBorder)
    } finally {
        if (isClosed) release()
    }

    /**
     * Gives the memory back. A search of the level still running gets its blocks, which are not kept any more.
     */
    @Synchronized
    override fun close() {
        isClosed = true
        release()
    }

    private fun copy(
        sections: Long2ObjectMap<PalettedContainer<BlockState>?>,
        setBorder: (NativeWorld) -> Unit,
    ): NativeRegion {
        val world = world()
        setBorder(world)
        val box = BoundingBox.encapsulatingPositions(sections.keys.map { SectionPos.of(it).origin() }).orElse(EMPTY)
        removeUnknown(world, sections, box)
        makeRoom(world, sections)
        for (entry in sections.long2ObjectEntrySet()) {
            val (key, states) = entry.longKey to entry.value
            if (copied.containsKey(key) && copied.get(key) === states) continue
            val (x, y, z) = Triple(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key))
            if (states == null) world.putAir(x, y, z) else world.putStates(x, y, z, states)
            copied.put(key, states)
        }
        return world.region(
            BlockPos(box.minX(), box.minY(), box.minZ()),
            BlockPos(box.maxX(), box.maxY(), box.maxZ()),
        )
    }

    private fun world(): NativeWorld {
        val registry = NativeBlocks.registry()
        world?.takeIf { registry === this.registry }?.let { return it }
        release()
        this.registry = registry
        return NativeWorld(registry, minY, height, Arena.ofAuto()).also { world = it }
    }

    private fun removeUnknown(world: NativeWorld, sections: Long2ObjectMap<*>, box: BoundingBox) {
        val unknown = copied.keys.filter { key ->
            val at = SectionPos.of(key).origin()
            !sections.containsKey(key) && box.isInside(at)
        }
        removeColumns(world, unknown.mapTo(HashSet(), ::column))
    }

    /**
     * Drops the columns without one of [sections] when they would be too many together.
     */
    private fun makeRoom(world: NativeWorld, sections: Long2ObjectMap<*>) {
        val missing = sections.keys.count { !copied.containsKey(it) }
        if (missing == 0 || copied.size + missing <= MAX_SECTIONS) return
        removeColumns(world, copied.keys.mapTo(HashSet(), ::column) - sections.keys.mapTo(HashSet(), ::column))
    }

    private fun removeColumns(world: NativeWorld, columns: Set<Pair<Int, Int>>) {
        for ((x, z) in columns) world.removeColumn(x, z)
        copied.keys.removeIf { column(it) in columns }
    }

    private fun release() {
        world?.let { removeColumns(it, copied.keys.mapTo(HashSet(), ::column)) }
        world = null
    }

    private fun column(section: Long) = SectionPos.x(section) to SectionPos.z(section)

    private companion object {
        const val MAX_SECTIONS = 1024
        val EMPTY = BoundingBox(McBlockPos.ZERO)
    }
}
