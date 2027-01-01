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
import kotlin.math.abs

/**
 * The blocks of one level around its players, kept in the library from tick to tick: a section is copied once, the
 * nearest first and only a few each tick, later only the blocks the host reports with [blockChanged] and
 * [columnChanged]. Every call belongs on the thread that ticks the level.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public abstract class LiveBlocks(public val registry: NativeRegistry) {

    protected abstract val border: WorldBorder

    /**
     * Counts the ticks of the level.
     */
    protected abstract val gameTime: Long

    /**
     * How long sections are copied in one tick.
     */
    internal var sliceNanos = 500_000L

    private val world: NativeWorld by lazy { newWorld(registry) }
    private val sections = LongOpenHashSet()
    private val stale = LongOpenHashSet()
    private val changed = LongOpenHashSet()
    private val areas = ArrayList<Area>()
    private var calls = 0L
    private var tick = Long.MIN_VALUE
    private var spentNanos = 0L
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
            if (!area.hasColumn(x, z)) continue
            area.isComplete = false
            area.hasNew = true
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
        val at = section(x, y, z)
        if (at !in sections || !stale.add(at)) return
        sectionMissed(x, y, z)
        for (area in areas) {
            if (area.hasColumn(x, z)) area.isComplete = false
        }
    }

    /**
     * Whether the terrain at [pos] has the blocks at [other].
     *
     * @agent claude-opus-5-6
     */
    internal fun hasCopied(pos: BlockPos, other: BlockPos): Boolean {
        val isInside = areas.any { it.isAround(pos) && it.contains(other) }
        return isInside && section(other.x shr SECTION, other.y shr SECTION, other.z shr SECTION) in sections
    }

    /**
     * The library's ids of the blocks at [cells], as far as they are copied.
     */
    internal fun stateIds(cells: List<BlockPos>): List<Pair<BlockPos, Int>> =
        cells.mapNotNull { pos -> world.getBlock(pos.x, pos.y, pos.z)?.let { pos to it } }

    /**
     * What a walker near [pos] asks about these blocks, as they are now; null until those around it are copied. Null for
     * [canSprint] takes what is there.
     */
    internal fun terrainAt(pos: BlockPos, canSprint: Boolean? = null): MemorySegment? {
        calls++
        if (tick != gameTime) {
            tick = gameTime
            spentNanos = 0
        }
        copyChanged()
        followBorder()
        val area = areas.firstOrNull { (canSprint ?: it.canSprint) == it.canSprint && it.isAround(pos) }
            ?: Area(pos, canSprint ?: true).also(areas::add)
        area.usedAt = calls
        if (areas.size > 1 && areas.removeIf { calls - it.usedAt > KEPT_CALLS }) dropColumns()
        return area.terrain(pos)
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
        if (changed.size > MOST_CHANGES) {
            changed.forEach { at ->
                val pos = BlockPos.of(at)
                copyAgain(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
            }
            changed.clear()
            return
        }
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
        private val missing = ArrayDeque<BlockPos>()

        var usedAt = 0L
        var isCurrent = false
        var isComplete = false
        var hasNew = false
        private var isWaiting = true

        fun isAround(pos: BlockPos) = cubeOf(pos) == cube

        fun contains(pos: BlockPos) = pos.x in min.x..max.x && pos.y in min.y..max.y && pos.z in min.z..max.z

        fun hasColumn(x: Int, z: Int) = x in (min.x shr SECTION)..(max.x shr SECTION) &&
            z in (min.z shr SECTION)..(max.z shr SECTION)

        fun terrain(pos: BlockPos): MemorySegment? {
            if (!isComplete) findMissing(pos)
            copyMissing()
            if (missing.any { it.isNear(pos) && section(it.x, it.y, it.z) !in sections }) {
                isWaiting = true
                return null
            }
            if (hasNew && (isWaiting || missing.isEmpty())) isCurrent = false
            terrain?.takeIf { isCurrent }?.let { return it }
            isWaiting = false
            hasNew = false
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

        private fun BlockPos.isNear(pos: BlockPos) = maxOf(
            abs(x - (pos.x shr SECTION)), abs(y - (pos.y shr SECTION)), abs(z - (pos.z shr SECTION)),
        ) <= 1

        private fun findMissing(pos: BlockPos) {
            isComplete = true
            missing.clear()
            for (x in (min.x shr SECTION)..(max.x shr SECTION)) {
                for (z in (min.z shr SECTION)..(max.z shr SECTION)) {
                    for (y in (min.y shr SECTION)..(max.y shr SECTION)) {
                        val at = section(x, y, z)
                        if (at !in sections || at in stale) missing += BlockPos(x, y, z)
                    }
                }
            }
            val center = BlockPos(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
            missing.sortBy(center::distSqr)
        }

        private fun copyMissing() {
            if (missing.isEmpty() || spentNanos >= sliceNanos) return
            val end = System.nanoTime() + sliceNanos - spentNanos
            do {
                val next = missing.removeFirst()
                val at = section(next.x, next.y, next.z)
                val isStale = stale.remove(at)
                if ((isStale || at !in sections) && putSection(world, next.x, next.y, next.z)) {
                    sections.add(at)
                    val corner = BlockPos(next.x shl SECTION, next.y shl SECTION, next.z shl SECTION)
                    for (area in areas) {
                        if (area.contains(corner)) area.hasNew = true
                    }
                }
            } while (missing.isNotEmpty() && System.nanoTime() < end)
            spentNanos = sliceNanos - (end - System.nanoTime())
        }
    }

    private companion object {
        const val SECTION = 4
        const val CUBE = 32
        const val WIDTH = 3 * CUBE
        const val SIDES = 4
        const val KEPT_CALLS = 2000L
        const val MOST_CHANGES = 256

        fun section(x: Int, y: Int, z: Int): Long = BlockPos.asLong(x, y, z)

        fun cubeOf(pos: BlockPos) =
            BlockPos(Math.floorDiv(pos.x, CUBE), Math.floorDiv(pos.y, CUBE), Math.floorDiv(pos.z, CUBE))
    }
}
