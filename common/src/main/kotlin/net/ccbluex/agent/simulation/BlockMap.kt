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
package net.ccbluex.agent.simulation

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.BlockPos

/**
 * A value for each block, null until it is set. Blocks next to each other share a section, and the sections looked up
 * last are kept at hand, so that it is quick to go over neighbours.
 *
 * @agent claude-opus-5-6
 */
internal class BlockMap<T : Any> {

    private class Section(val key: Long) {
        val values = arrayOfNulls<Any>(SIZE * SIZE * SIZE)
    }

    private val sections = Long2ObjectOpenHashMap<Section>()
    private val recent = arrayOfNulls<Section>(8)

    @Suppress("UNCHECKED_CAST")
    operator fun get(x: Int, y: Int, z: Int): T? = section(x, y, z).values[index(x, y, z)] as T?

    operator fun set(x: Int, y: Int, z: Int, value: T) {
        section(x, y, z).values[index(x, y, z)] = value
    }

    fun clear() {
        sections.clear()
        recent.fill(null)
    }

    private fun section(x: Int, y: Int, z: Int): Section {
        val sectionX = x shr BITS
        val sectionY = y shr BITS
        val sectionZ = z shr BITS
        val key = BlockPos.asLong(sectionX, sectionY, sectionZ)
        val slot = (sectionX and 1 shl 2) or (sectionY and 1 shl 1) or (sectionZ and 1)
        val last = recent[slot]
        if (last != null && last.key == key) {
            return last
        }
        val section = sections.get(key) ?: Section(key).also { sections.put(key, it) }
        recent[slot] = section
        return section
    }

    private fun index(x: Int, y: Int, z: Int): Int =
        (x and SIZE - 1 shl 2 * BITS) or (z and SIZE - 1 shl BITS) or (y and SIZE - 1)

    private companion object {
        const val BITS = 3
        const val SIZE = 1 shl BITS
    }
}
