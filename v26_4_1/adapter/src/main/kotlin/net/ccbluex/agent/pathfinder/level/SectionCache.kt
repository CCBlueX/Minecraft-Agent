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

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.natives.LiveBlocks
import net.ccbluex.agent.v26_4_1.BlockEntries
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.level.chunk.status.ChunkStatus
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Copies of chunk sections for route searches, per level, kept until the section changes. The host reports changes
 * with [blockChanged], [columnChanged] and [forget]; every call belongs on the thread that ticks the level.
 *
 * From LiquidBounce: [SectionCache.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/world/SectionCache.kt#L43-L87)
 *
 * @agent claude-opus-5-5
 */
public object SectionCache {

    private const val MAX_SECTIONS = 4096

    private val levels = Collections.synchronizedMap(WeakHashMap<Level, Copies>())

    private class Copies(level: Level) {
        val sections = Long2ObjectLinkedOpenHashMap<PalettedContainer<BlockState>?>()
        val native = SectionCopies(level.minY, level.height)
        var live: LiveSections? = null
    }

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    public fun capture(level: Level, region: BlockRegion): LevelSnapshot {
        val copies = levels.getOrPut(level) { Copies(level) }
        val minSectionY = SectionPos.blockToSectionCoord(max(region.minY, level.minY))
        val maxSectionY = SectionPos.blockToSectionCoord(min(region.maxY, level.maxY))
        val sections = Long2ObjectOpenHashMap<PalettedContainer<BlockState>?>()

        for (chunkX in SectionPos.blockToSectionCoord(region.minX)..SectionPos.blockToSectionCoord(region.maxX)) {
            for (chunkZ in SectionPos.blockToSectionCoord(region.minZ)..SectionPos.blockToSectionCoord(region.maxZ)) {
                val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: continue
                for (sectionY in minSectionY..maxSectionY) {
                    val key = SectionPos.asLong(chunkX, sectionY, chunkZ)
                    val section = chunk.getSection(level.getSectionIndexFromSectionY(sectionY))
                    sections.put(key, copies.sections.copyOf(key, section))
                }
            }
        }

        while (copies.sections.size > max(MAX_SECTIONS, sections.size)) {
            copies.sections.removeFirst()
        }

        val border = level.worldBorder
        return LevelSnapshot(
            level.minY, level.height, sections,
            border.minX, border.maxX, border.minZ, border.maxZ, copies.native,
        )
    }

    /**
     * The blocks the library walks on; null before it made its first registry.
     *
     * @agent claude-opus-5-6
     */
    internal fun live(level: Level): LiveBlocks? {
        val registry = BlockEntries.last ?: return null
        val copies = levels.getOrPut(level) { Copies(level) }
        copies.live?.takeIf { it.registry === registry }?.let { return it }
        return LiveSections(WeakReference(level), registry).also { copies.live = it }
    }

    /**
     * A block changed, alone or as part of a section update.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    public fun blockChanged(level: Level, pos: BlockPos) {
        val copies = levels[level] ?: return
        copies.sections.remove(SectionPos.asLong(pos))
        copies.live?.blockChanged(pos.toAgent())
    }

    /**
     * @agent claude-opus-5-6
     */
    internal fun sectionChanged(level: Level, x: Int, y: Int, z: Int) {
        levels[level]?.sections?.remove(SectionPos.asLong(x, y, z))
    }

    /**
     * The chunk column was loaded or unloaded.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    public fun columnChanged(level: Level, chunkX: Int, chunkZ: Int) {
        val copies = levels[level] ?: return
        copies.sections.keys.removeIf { SectionPos.x(it) == chunkX && SectionPos.z(it) == chunkZ }
        copies.live?.columnChanged(chunkX, chunkZ)
    }

    /**
     * The level was left or replaced.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    public fun forget(level: Level) {
        levels.remove(level)?.native?.close()
    }

    private fun Long2ObjectLinkedOpenHashMap<PalettedContainer<BlockState>?>.copyOf(
        key: Long,
        section: LevelChunkSection,
    ): PalettedContainer<BlockState>? {
        if (containsKey(key)) {
            return getAndMoveToLast(key)
        }

        val copy = if (section.hasOnlyAir()) null else section.states.copy()
        putAndMoveToLast(key, copy)
        return copy
    }

}
