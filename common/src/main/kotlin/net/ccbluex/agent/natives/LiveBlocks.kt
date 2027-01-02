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

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.WorldBorder
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs

/**
 * The blocks of one level around its players, kept in the library from tick to tick: a section is copied once, the
 * nearest first and only a few each tick, later only the blocks the host reports with [blockChanged] and
 * [columnChanged]. Every call belongs on the thread that ticks the level; what takes long with the copies runs on
 * others meanwhile.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public abstract class LiveBlocks(public val registry: BlockRegistry) {

    protected abstract val border: WorldBorder

    /**
     * Counts the ticks of the level.
     */
    protected abstract val gameTime: Long

    /**
     * How long sections are copied in one tick.
     */
    internal var sliceNanos = 200_000L

    internal var executor: Executor = ForkJoinPool.commonPool()

    private val world: LevelSections by lazy { newWorld(registry) }

    /**
     * Held by whoever reads or writes [world].
     */
    private val lock = ReentrantLock()
    private val sections = LongOpenHashSet()

    /**
     * The sections on their way to [world], each with the number of its copy.
     */
    private val copying = Long2LongOpenHashMap()
    private var copies = 0L
    private val arrived = ConcurrentLinkedQueue<Copy>()
    private var work: CompletableFuture<Void> = CompletableFuture.completedFuture(null)

    @Volatile
    private var failure: Throwable? = null

    private val stale = LongOpenHashSet()
    private val changed = LongOpenHashSet()
    private val areas = ArrayList<Area>()
    private var tick = Long.MIN_VALUE
    private var spentNanos = 0L
    private var bounds: List<Double> = emptyList()

    protected abstract fun newWorld(registry: BlockRegistry): LevelSections

    /**
     * Copies the section [x] [y] [z]; what it returns puts the copy into a world, on any thread. Null while its chunk
     * is not loaded.
     */
    protected abstract fun copySection(x: Int, y: Int, z: Int): ((LevelSections) -> Unit)?

    /**
     * Copies the block at [pos] to [world].
     */
    protected abstract fun putBlock(world: LevelSections, pos: BlockPos)

    /**
     * The library's id of the block that is at [pos] now.
     */
    protected abstract fun stateIdAt(pos: BlockPos): Int

    /**
     * The block at [pos] is another one now, or will be by the next tick.
     */
    public fun blockChanged(pos: BlockPos) {
        val at = section(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
        if (isKept(at)) changed.add(pos.asLong())
    }

    /**
     * The chunk [x] [z] was loaded or unloaded.
     */
    public fun columnChanged(x: Int, z: Int) {
        val isCopying = copying.keys.removeIf { isIn(it, x, z) }
        if (sections.removeIf { isIn(it, x, z) } || isCopying) lock.withLock { world.removeColumn(x, z) }
        for (area in areas) {
            if (!area.hasColumn(x, z)) continue
            area.isComplete = false
            area.hasNew = true
        }
    }

    private fun isIn(section: Long, x: Int, z: Int) = BlockPos.of(section).let { it.x == x && it.z == z }

    private fun isKept(section: Long) = section in sections || copying.containsKey(section)

    /**
     * The section [x] [y] [z] holds changes nobody reported, as plugins that set many blocks make them.
     */
    protected open fun sectionMissed(x: Int, y: Int, z: Int) {}

    /**
     * Whether the blocks [step] stands on and goes through are as they were copied, as not every change is reported.
     */
    internal fun refresh(step: Step): Boolean {
        if (!lock.tryLock()) return false
        try {
            for (y in -1..1) {
                val pos = step.to.above(y)
                val known = world.getBlock(pos.x, pos.y, pos.z) ?: continue
                if (known == stateIdAt(pos)) continue
                copyAgain(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
                areas.forEach { if (it.contains(pos)) it.isWrong = true }
                return false
            }
            return true
        } finally {
            lock.unlock()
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
        if (!isKept(at) || !stale.add(at)) return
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
    internal fun stateIds(cells: List<BlockPos>): List<Pair<BlockPos, Int>> = lock.withLock {
        cells.mapNotNull { pos -> world.getBlock(pos.x, pos.y, pos.z)?.let { pos to it } }
    }

    /**
     * What a walker of [traits] near [pos] asks about these blocks, as they are now; null until those around it are
     * copied.
     *
     * @agent claude-opus-5-6
     */
    internal fun terrainAt(pos: BlockPos, traits: MotionTraits): MemorySegment? {
        if (tick != gameTime) {
            tick = gameTime
            spentNanos = 0
            followBorder()
        }
        rethrow()
        collect()
        copyChanged()
        val area = areas.firstOrNull { it.fits(traits) && it.isAround(pos) }
            ?: Area(pos, traits).also(areas::add)
        area.usedAt = tick
        if (areas.size > 1 && areas.removeIf { tick - it.usedAt > KEPT_TICKS }) dropColumns()
        return area.terrain(pos)
    }

    private fun followBorder() {
        val border = border
        val isSame = bounds.size == SIDES && bounds[0] == border.minX && bounds[1] == border.minZ &&
            bounds[2] == border.maxX && bounds[3] == border.maxZ
        if (isSame) return
        bounds = listOf(border.minX, border.minZ, border.maxX, border.maxZ)
        lock.withLock { world.setBorder(border.minX, border.minZ, border.maxX, border.maxZ) }
        for (area in areas) area.isCurrent = false
    }

    private fun dropColumns() {
        val columns = HashSet<Pair<Int, Int>>()
        sections.forEach { at -> BlockPos.of(at).let { columns += it.x to it.z } }
        for ((x, z) in columns) {
            if (areas.none { it.hasColumn(x, z) }) columnChanged(x, z)
        }
    }

    /**
     * Copies what changed, but in sections still on their way, which [collect] has first.
     */
    private fun copyChanged() {
        if (changed.isEmpty() || !lock.tryLock()) return
        try {
            val isMuch = changed.size > MOST_CHANGES
            changed.removeIf { at ->
                val pos = BlockPos.of(at)
                val (x, y, z) = Triple(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
                when {
                    isMuch -> copyAgain(x, y, z)
                    copying.containsKey(section(x, y, z)) -> return@removeIf false
                    else -> copyBlock(pos)
                }
                true
            }
        } finally {
            lock.unlock()
        }
    }

    private fun copyBlock(pos: BlockPos) {
        putBlock(world, pos)
        for (area in areas) {
            if (area.contains(pos)) area.isCurrent = false
        }
    }

    /**
     * Runs [task] after those before it, off the thread that ticks the level.
     */
    private fun later(task: () -> Unit) {
        work = work.thenRunAsync({
            try {
                task()
            } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
                failure = e
            }
        }, executor)
    }

    private fun rethrow() {
        val thrown = failure ?: return
        failure = null
        copying.clear()
        for (area in areas) area.restart()
        throw thrown
    }

    /**
     * Counts the sections that came to [world] as there.
     */
    private fun collect() {
        while (true) {
            val copy = arrived.poll() ?: return
            val pos = BlockPos.of(copy.section)
            if (copying.containsKey(copy.section) && copying.get(copy.section) == copy.number) {
                copying.remove(copy.section)
                sections.add(copy.section)
                val corner = BlockPos(pos.x shl SECTION, pos.y shl SECTION, pos.z shl SECTION)
                for (area in areas) {
                    if (area.contains(corner)) area.hasNew = true
                }
            } else if (sections.none { isIn(it, pos.x, pos.z) } && copying.keys.none { isIn(it, pos.x, pos.z) }) {
                lock.withLock { world.removeColumn(pos.x, pos.z) }
            }
        }
    }

    private class Copy(val section: Long, val number: Long, val put: (LevelSections) -> Unit)

    /**
     * The sections around a cube of blocks; every walker inside the cube shares them.
     *
     * @agent claude-opus-5-6
     */
    private inner class Area(pos: BlockPos, private val traits: MotionTraits) {
        private val cube = cubeOf(pos)
        private val min = BlockPos((cube.x - 1) * CUBE, (cube.y - 1) * CUBE, (cube.z - 1) * CUBE)
        private val max = min.offset(WIDTH - 1, WIDTH - 1, WIDTH - 1)
        private var terrain: MemorySegment? = null
        private val missing = ArrayDeque<BlockPos>()

        @Volatile
        private var built: MemorySegment? = null
        private var isBuilding = false

        var usedAt = 0L

        /**
         * Whether [terrain], or the one being built, has every change.
         */
        var isCurrent = false
        var isComplete = false
        var hasNew = true
        private var isWaiting = true

        /**
         * Whether [terrain] shows a block that is another one, so nobody may walk by it until the next one is built.
         */
        var isWrong = false

        /** @agent claude-opus-5-6 */
        fun fits(walker: MotionTraits) = walker.canSprint == traits.canSprint && walker.scale == traits.scale &&
            walker.stepHeight == traits.stepHeight

        fun isAround(pos: BlockPos) = Math.floorDiv(pos.x, CUBE) == cube.x && Math.floorDiv(pos.y, CUBE) == cube.y &&
            Math.floorDiv(pos.z, CUBE) == cube.z

        fun contains(pos: BlockPos) = pos.x in min.x..max.x && pos.y in min.y..max.y && pos.z in min.z..max.z

        fun hasColumn(x: Int, z: Int) = x in (min.x shr SECTION)..(max.x shr SECTION) &&
            z in (min.z shr SECTION)..(max.z shr SECTION)

        fun restart() {
            isComplete = false
            isBuilding = false
            hasNew = true
        }

        fun terrain(pos: BlockPos): MemorySegment? {
            val isCopied = isComplete && missing.isEmpty() && copying.isEmpty()
            val isChanging = hasNew || isBuilding || isWaiting || isWrong
            if (isCopied && isCurrent && !isChanging) return terrain
            if (!isComplete) findMissing(pos)
            if (copyMissing()) collect()
            if (isWrong && !startAgain()) return null
            if (isNearMissing(pos)) {
                isWaiting = true
                return null
            }
            if (hasNew && !isBuilding && (isWaiting || missing.isEmpty() && copying.isEmpty())) build()
            built?.let {
                terrain = it
                built = null
                isBuilding = false
                isWaiting = false
            }
            if (!isWaiting && !isCurrent) update()
            return terrain.takeIf { !isWaiting }
        }

        /**
         * Forgets what was built before every copy arrived; false while some are on their way.
         */
        private fun startAgain(): Boolean {
            if (missing.isNotEmpty() || !copying.isEmpty() || isBuilding && built == null) return false
            built = null
            isBuilding = false
            isWrong = false
            isWaiting = true
            hasNew = true
            return true
        }

        /**
         * Has a terrain built with all that is there, as long as the last one goes on.
         */
        private fun build() {
            val region = region() ?: return
            isBuilding = true
            hasNew = false
            isCurrent = true
            later {
                built = region.use {
                    it.toTerrain(Arena.ofAuto(), traits, canOpenDoors = true, registry.rules).also(::buildTerrain)
                }
            }
        }

        /**
         * Changes [terrain] where a few blocks did; one being built has to come first.
         */
        private fun update() {
            val old = terrain
            if (old == null || isBuilding) return
            region()?.use(fun(region) {
                region.updateTerrain(old)
                isCurrent = true
            })
        }

        private fun region(): LevelRegion? {
            if (!lock.tryLock()) return null
            return try {
                world.region(min, max)
            } finally {
                lock.unlock()
            }
        }

        private fun isNearMissing(pos: BlockPos): Boolean {
            val (x, y, z) = Triple(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
            if (missing.any { it.isNear(x, y, z) && section(it.x, it.y, it.z) !in sections }) return true
            return !copying.isEmpty() && copying.keys.any { it !in sections && BlockPos.of(it).isNear(x, y, z) }
        }

        private fun BlockPos.isNear(x: Int, y: Int, z: Int) =
            maxOf(abs(this.x - x), abs(this.y - y), abs(this.z - z)) <= 1

        private fun findMissing(pos: BlockPos) {
            isComplete = true
            missing.clear()
            for (x in (min.x shr SECTION)..(max.x shr SECTION)) {
                for (z in (min.z shr SECTION)..(max.z shr SECTION)) {
                    for (y in (min.y shr SECTION)..(max.y shr SECTION)) {
                        val at = section(x, y, z)
                        if (!isKept(at) || at in stale) missing += BlockPos(x, y, z)
                    }
                }
            }
            val center = BlockPos(pos.x shr SECTION, pos.y shr SECTION, pos.z shr SECTION)
            missing.sortBy(center::distSqr)
        }

        private fun copyMissing(): Boolean {
            if (missing.isEmpty() || spentNanos >= sliceNanos) return false
            val end = System.nanoTime() + sliceNanos - spentNanos
            val found = ArrayList<Copy>()
            do {
                val next = missing.removeFirst()
                val at = section(next.x, next.y, next.z)
                if (!stale.remove(at) && isKept(at)) continue
                val put = copySection(next.x, next.y, next.z) ?: continue
                copying.put(at, ++copies)
                found += Copy(at, copies, put)
            } while (missing.isNotEmpty() && System.nanoTime() < end)
            spentNanos = sliceNanos - (end - System.nanoTime())
            if (found.isNotEmpty()) later { put(found) }
            return found.isNotEmpty()
        }
    }

    private fun put(found: List<Copy>) {
        for (copy in found) {
            lock.withLock { copy.put(world) }
            arrived += copy
        }
    }

    private companion object {
        const val SECTION = 4
        const val CUBE = 32
        const val WIDTH = 3 * CUBE
        const val SIDES = 4
        const val KEPT_TICKS = 600L
        const val MOST_CHANGES = 256

        fun section(x: Int, y: Int, z: Int): Long = BlockPos.asLong(x, y, z)

        fun cubeOf(pos: BlockPos) =
            BlockPos(Math.floorDiv(pos.x, CUBE), Math.floorDiv(pos.y, CUBE), Math.floorDiv(pos.z, CUBE))
    }
}
