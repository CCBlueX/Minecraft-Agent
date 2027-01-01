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
package net.ccbluex.agent.pathfinder.run

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.Mth

/**
 * Spatial index of fall-reducing landing spots (slime, beds, hay, honey, climbables, surface water), bucketed by
 * 4x4 columns for O(1) mid-air checks and local deep-drop target lookup.
 *
 * @agent gemini-4-neon
 */
internal class Cushions {

    private val byColumn = Long2ObjectOpenHashMap<ArrayList<Spot>>()
    private val nearColumns = LongOpenHashSet()
    private val waterColumns = LongOpenHashSet()

    /**
     * Records [spot] as a fall-reducing cushion. At most one water cushion is kept per horizontal block column so
     * lakes do not bloat local lookups.
     */
    fun register(spot: Spot) {
        if (spot.isWater && !waterColumns.add(columnKey(spot.x, spot.z))) {
            return
        }
        val cx = spot.x shr CELL_SHIFT
        val cz = spot.z shr CELL_SHIFT
        val key = columnKey(cx, cz)
        val bucket = byColumn.get(key) ?: ArrayList<Spot>(4).also { byColumn.put(key, it) }
        bucket.add(spot)
        for (dx in -NEAR_CELLS..NEAR_CELLS) {
            for (dz in -NEAR_CELLS..NEAR_CELLS) {
                nearColumns.add(columnKey(cx + dx, cz + dz))
            }
        }
    }

    /**
     * Whether ([x], [z]) lies within deep-drop reach of any registered cushion.
     */
    fun isNear(x: Double, z: Double): Boolean = nearColumns.isNotEmpty() &&
        nearColumns.contains(columnKey(Mth.floor(x) shr CELL_SHIFT, Mth.floor(z) shr CELL_SHIFT))

    /**
     * Whether block column ([x], [z]) has any nearby cushions to target.
     */
    fun hasNearBlock(x: Int, z: Int): Boolean =
        nearColumns.isNotEmpty() && nearColumns.contains(columnKey(x shr CELL_SHIFT, z shr CELL_SHIFT))

    /**
     * Visits every cushion in columns within [NEAR_CELLS] cells of block ([x], [z]).
     */
    inline fun forEachNear(x: Int, z: Int, action: (Spot) -> Unit) {
        if (!hasNearBlock(x, z)) return
        val cx = x shr CELL_SHIFT
        val cz = z shr CELL_SHIFT
        for (dx in -NEAR_CELLS..NEAR_CELLS) {
            for (dz in -NEAR_CELLS..NEAR_CELLS) {
                val bucket = bucketAt(cx + dx, cz + dz) ?: continue
                for (i in bucket.indices) {
                    action(bucket[i])
                }
            }
        }
    }

    internal fun bucketAt(cx: Int, cz: Int): ArrayList<Spot>? = byColumn.get(columnKey(cx, cz))

    private fun columnKey(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xFFFFFFFFL)

    companion object {
        const val CELL_SHIFT = 2
        const val NEAR_CELLS = 3
    }
}
