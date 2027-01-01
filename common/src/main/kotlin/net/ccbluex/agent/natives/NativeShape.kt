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

import net.ccbluex.agent.InternalAgentApi
import java.lang.foreign.MemorySegment

/**
 * Collision boxes of a block, six numbers each, with the coordinates of the game's voxel grid along x, y and z. The
 * grid decides how far a player steps up; without one the edges of the boxes are it.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativeShape(internal val boxes: DoubleArray, internal val coords: List<DoubleArray> = NO_GRID) {

    init {
        require(boxes.size % BOX == 0) { "A shape needs six numbers per box" }
        require(coords.size == NO_GRID.size) { "A shape needs coordinates along three axes" }
    }

    override fun equals(other: Any?): Boolean = other is NativeShape && boxes.contentEquals(other.boxes) &&
        coords.indices.all { coords[it].contentEquals(other.coords[it]) }

    override fun hashCode(): Int = coords.fold(boxes.contentHashCode()) { hash, axis ->
        hash * 31 + axis.contentHashCode()
    }

    @InternalAgentApi
    public companion object {
        internal const val BOX = 6
        private val NO_GRID = List(3) { DoubleArray(0) }

        @JvmField
        public val EMPTY: NativeShape = NativeShape(DoubleArray(0))
    }
}

/**
 * The shape of one block whose shape depends on where it is; [cell] is `y << 8 | z << 4 | x` in its section.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class PlacedShape(internal val cell: Int, internal val shape: NativeShape)

/**
 * Shapes by index, each one once, as the library reads them.
 *
 * @agent claude-opus-5-6
 */
internal class ShapeTable {
    private val indices = LinkedHashMap<NativeShape, Int>()

    val size: Int get() = indices.size

    fun indexOf(shape: NativeShape): Int = indices.getOrPut(shape) { indices.size }

    fun counts(): MemorySegment {
        val counts = ShortArray(size * COUNTS)
        indices.keys.forEachIndexed { index, shape ->
            counts[index * COUNTS] = (shape.boxes.size / NativeShape.BOX).toShort()
            shape.coords.forEachIndexed { axis, coords -> counts[index * COUNTS + 1 + axis] = coords.size.toShort() }
        }
        return MemorySegment.ofArray(counts)
    }

    fun numbers(): DoubleArray {
        val parts = indices.keys.flatMap { shape -> listOf(shape.boxes) + shape.coords }
        val numbers = DoubleArray(parts.sumOf { it.size })
        var offset = 0
        for (part in parts) {
            part.copyInto(numbers, offset)
            offset += part.size
        }
        return numbers
    }

    private companion object {
        const val COUNTS = 4
    }
}
