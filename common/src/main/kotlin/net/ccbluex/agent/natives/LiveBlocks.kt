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

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.WorldBorder
import net.ccbluex.agent.pathfinder.walk.Step
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment

/**
 * The blocks of one level around its players, kept in the library from tick to tick: a section is copied once, later
 * only the blocks the host reports with [blockChanged] and [columnChanged]. Every call belongs on the thread that
 * ticks the level.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public abstract class LiveBlocks(public val registry: NativeRegistry) {

    protected abstract val border: WorldBorder

    private val world: NativeWorld by lazy { newWorld(registry) }
    private val sections = LongOpenHashSet()
    private val changed = LongOpenHashSet()
    private val areas = ArrayList<Area>()
    private var tick = 0L
    private var bounds: List<Double> = emptyList()

    protected abstract fun newWorld(registry: NativeRegistry): NativeWorld

    /**
     * Copies the section [x] [y] [z] to [world]; false while its chunk is not loaded.
     */
    protected abstract fun putSection(world: NativeWorld, x: Int, y: Int, z: Int): Boolean

    /**
     * Copies the block at [pos] to [world].
     */
    protected abstract fun putBlock(world: NativeWorld, pos: BlockPos)

    /**
     * The library's id of the block that is at [pos] now.
     */
    protected abstract fun stateIdAt(pos: BlockPos): Int

    /**
     * The block at [pos] is another one now, or will be by the next tick.
     */
    public fun blockChanged(pos: BlockPos) {
        if (section(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION) in sections) changed.add(pos.asLong())
    }

    /**
     * The chunk [x] [z] was loaded or unloaded.
     */
    public fun columnChanged(x: Int, z: Int) {
        if (sections.removeIf { at -> BlockPos.of(at).let { it.x == x && it.z == z } }) world.removeColumn(x, z)
        for (area in areas) {
            if (area.hasColumn(x, z)) area.isComplete = false
        }
    }

    /**
     * The section [x] [y] [z] holds changes nobody reported, as plugins that set many blocks make them.
     */
    protected open fun sectionMissed(x: Int, y: Int, z: Int) {}

    /**
     * Looks at the blocks [step] stands on and goes through, as not every change is reported.
     */
    internal fun refresh(step: Step) {
        for (y in -1..1) {
            val pos = step.to.above(y)
            val known = world.getBlock(pos.x, pos.y, pos.z) ?: continue
            if (known != stateIdAt(pos)) return copyAgain(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
        }
    }

    /**
     * Copies the sections within half a section of [pos] again, where something is not as it was copied.
     */
    internal fun refreshAround(pos: BlockPos) {
        val half = 1 shl SECTION - 1
        for (x in (pos.x - half shr SECTION)..(pos.x + half shr SECTION)) {
            for (y in (pos.y - half shr SECTION)..(pos.y + half shr SECTION)) {
                for (z in (pos.z - half shr SECTION)..(pos.z + half shr SECTION)) copyAgain(x, y, z)
            }
        }
    }

    private fun copyAgain(x: Int, y: Int, z: Int) {
        if (!sections.remove(section(x, y, z))) return
        sectionMissed(x, y, z)
        for (area in areas) {
            if (area.hasColumn(x, z)) area.isComplete = false
        }
    }

    /**
     * The library's ids of the blocks at [cells], as far as they are copied.
     */
    internal fun stateIds(cells: List<BlockPos>): List<Pair<BlockPos, Int>> =
        cells.mapNotNull { pos -> world.getBlock(pos.x, pos.y, pos.z)?.let { pos to it } }

    /**
     * What a walker near [pos] asks about these blocks, as they are now. Null for [canSprint] takes what is there.
     */
    internal fun terrainAt(pos: BlockPos, canSprint: Boolean? = null): MemorySegment {
        tick++
        copyChanged()
        followBorder()
        val area = areas.firstOrNull { (canSprint ?: it.canSprint) == it.canSprint && it.isAround(pos) }
            ?: Area(pos, canSprint ?: true).also(areas::add)
        area.usedAt = tick
        if (areas.size > 1 && areas.removeIf { tick - it.usedAt > KEPT_CALLS }) dropColumns()
        return area.terrain()
    }

    private fun followBorder() {
        val isSame = bounds.size == SIDES && bounds[0] == border.minX && bounds[1] == border.minZ &&
            bounds[2] == border.maxX && bounds[3] == border.maxZ
        if (isSame) return
        bounds = listOf(border.minX, border.minZ, border.maxX, border.maxZ)
        world.setBorder(border.minX, border.minZ, border.maxX, border.maxZ)
        for (area in areas) area.isCurrent = false
    }

    private fun dropColumns() {
        val columns = HashSet<Pair<Int, Int>>()
        sections.forEach { at -> BlockPos.of(at).let { columns += it.x to it.z } }
        for ((x, z) in columns) {
            if (areas.none { it.hasColumn(x, z) }) columnChanged(x, z)
        }
    }

    private fun copyChanged() {
        if (changed.isEmpty()) return
        changed.forEach { at ->
            val pos = BlockPos.of(at)
            putBlock(world, pos)
            for (area in areas) {
                if (area.contains(pos)) area.isCurrent = false
            }
        }
        changed.clear()
    }

    /**
     * The sections around a cube of blocks; every walker inside the cube shares them.
     *
     * @agent claude-opus-5-6
     */
    private inner class Area(pos: BlockPos, val canSprint: Boolean) {
        private val cube = cubeOf(pos)
        private val min = BlockPos((cube.x - 1) * CUBE, (cube.y - 1) * CUBE, (cube.z - 1) * CUBE)
        private val max = min.offset(WIDTH - 1, WIDTH - 1, WIDTH - 1)
        private val arena = Arena.ofAuto()
        private var terrain: MemorySegment? = null

        var usedAt = 0L
        var isCurrent = false
        var isComplete = false

        fun isAround(pos: BlockPos) = cubeOf(pos) == cube

        fun contains(pos: BlockPos) = pos.x in min.x..max.x && pos.y in min.y..max.y && pos.z in min.z..max.z

        fun hasColumn(x: Int, z: Int) = x in (min.x shr SECTION)..(max.x shr SECTION) &&
            z in (min.z shr SECTION)..(max.z shr SECTION)

        fun terrain(): MemorySegment {
            if (!isComplete) copySections()
            terrain?.takeIf { isCurrent }?.let { return it }
            isCurrent = true
            return world.region(min, max).use { region ->
                val old = terrain
                if (old == null) {
                    region.toTerrain(arena, registry.rules, canOpenDoors = true, canSprint).also { terrain = it }
                } else {
                    old.also(region::updateTerrain)
                }
            }
        }

        private fun copySections() {
            isComplete = true
            for (x in (min.x shr SECTION)..(max.x shr SECTION)) {
                for (z in (min.z shr SECTION)..(max.z shr SECTION)) {
                    for (y in (min.y shr SECTION)..(max.y shr SECTION)) copySection(x, y, z)
                }
            }
        }

        private fun copySection(x: Int, y: Int, z: Int) {
            val at = section(x, y, z)
            if (at in sections || !putSection(world, x, y, z)) return
            sections.add(at)
            isCurrent = false
        }
    }

    private companion object {
        const val SECTION = 4
        const val CUBE = 32
        const val WIDTH = 3 * CUBE
        const val SIDES = 4
        const val KEPT_CALLS = 2000L

        fun section(x: Int, y: Int, z: Int): Long = BlockPos.asLong(x, y, z)

        fun cubeOf(pos: BlockPos) =
            BlockPos(Math.floorDiv(pos.x, CUBE), Math.floorDiv(pos.y, CUBE), Math.floorDiv(pos.z, CUBE))
    }
}
