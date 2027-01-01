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
import net.ccbluex.agent.math.BlockPos
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT

/**
 * The blocks of one level in the library. One thread writes it; a [NativeRegion] of it goes to any other.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativeWorld(
    private val registry: NativeRegistry,
    minY: Int,
    height: Int,
    private val arena: Arena = Arena.ofShared(),
) : AutoCloseable {

    internal val segment: MemorySegment =
        create(arena, FREE) { out -> NEW.invoke(registry.segment, minY, height, out) }

    public fun setBorder(minX: Double, minZ: Double, maxX: Double, maxZ: Double) {
        NativeLibrary.check(SET_BORDER.invoke(segment, minX, minZ, maxX, maxZ) as Int)
    }

    /**
     * Whether lava flows as fast as in the Nether.
     */
    public fun setFastLava(hasFastLava: Boolean) {
        NativeLibrary.check(SET_FAST_LAVA.invoke(segment, (if (hasFastLava) 1 else 0).toByte()) as Int)
    }

    /**
     * Fills the section [x] [y] [z] with air.
     */
    public fun putAir(x: Int, y: Int, z: Int) {
        put(x, y, z, AIR, EMPTY, emptyList())
    }

    /**
     * Fills a section from the first [length] bytes of [data], the block states as the game sends them.
     */
    public fun putPalette(x: Int, y: Int, z: Int, data: ByteArray, length: Int, placed: List<PlacedShape>) {
        put(x, y, z, PALETTE, MemorySegment.ofArray(data).asSlice(0, length.toLong()), placed)
    }

    /**
     * Fills a section from its 4096 [states] in y, z, x order; one the registry does not have is air, as in the game.
     */
    public fun putStates(x: Int, y: Int, z: Int, states: CharArray, placed: List<PlacedShape>) {
        put(x, y, z, STATES, MemorySegment.ofArray(known(states)), placed)
    }

    private fun known(states: CharArray): CharArray {
        val count = registry.stateCount
        if (states.all { it.code < count }) return states
        return CharArray(states.size) { if (states[it].code < count) states[it] else Char(0) }
    }

    private fun put(x: Int, y: Int, z: Int, format: Int, data: MemorySegment, placed: List<PlacedShape>) {
        val shapes = ShapeTable()
        val cells = ShortArray(placed.size * 2)
        placed.forEachIndexed { index, at ->
            cells[index * 2] = at.cell.toShort()
            cells[index * 2 + 1] = shapes.indexOf(at.shape).toShort()
        }
        val numbers = shapes.numbers()
        NativeLibrary.check(
            PUT_SECTION.invoke(
                segment, x, y, z, format, data, data.byteSize().toInt(), MemorySegment.ofArray(cells), placed.size,
                shapes.counts(), shapes.size, MemorySegment.ofArray(numbers), numbers.size,
            ) as Int,
        )
    }

    /**
     * Changes one block; [shape] only for a block whose shape depends on where it is. False when its section is not
     * there.
     */
    public fun setBlock(x: Int, y: Int, z: Int, state: Int, shape: NativeShape? = null): Boolean {
        require(state in 0 until registry.stateCount) { "There is no block state $state" }
        val shapes = ShapeTable()
        shape?.let(shapes::indexOf)
        val counts = if (shape == null) MemorySegment.NULL else shapes.counts()
        val numbers = shapes.numbers()
        return NativeLibrary.check(
            SET_BLOCK.invoke(
                segment, x, y, z, state.toShort(), counts, MemorySegment.ofArray(numbers), numbers.size,
            ) as Int,
        ) == 1
    }

    /**
     * The id of the state at [x] [y] [z]; null when its section is not there.
     */
    public fun getBlock(x: Int, y: Int, z: Int): Int? {
        val state = ShortArray(1)
        val status = NativeLibrary.check(GET_BLOCK.invoke(segment, x, y, z, MemorySegment.ofArray(state)) as Int)
        return if (status == 1) state[0].toInt() and STATE else null
    }

    public fun removeColumn(x: Int, z: Int) {
        NativeLibrary.check(REMOVE_COLUMN.invoke(segment, x, z) as Int)
    }

    /**
     * The sections from [min] to [max] as they are now.
     */
    public fun region(min: BlockPos, max: BlockPos): NativeRegion = NativeRegion(this, min, max)

    override fun close() {
        arena.close()
    }

    private companion object {
        const val AIR = 0
        const val PALETTE = 1
        const val STATES = 2
        const val STATE = 0xFFFF
        val EMPTY: MemorySegment = MemorySegment.ofArray(ByteArray(0))

        val NEW = NativeLibrary.function("ma_world_new", ADDRESS, JAVA_INT, JAVA_INT, ADDRESS)
        val FREE = NativeLibrary.function("ma_world_free", ADDRESS)
        val SET_BORDER =
            NativeLibrary.function("ma_world_set_border", ADDRESS, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE)
        val SET_FAST_LAVA = NativeLibrary.function("ma_world_set_fast_lava", ADDRESS, JAVA_BYTE)
        val PUT_SECTION = NativeLibrary.critical(
            "ma_world_put_section", ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS,
            JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT,
        )
        val SET_BLOCK = NativeLibrary.critical(
            "ma_world_set_block", ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_SHORT, ADDRESS, ADDRESS, JAVA_INT,
        )
        val GET_BLOCK = NativeLibrary.critical("ma_world_get_block", ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS)
        val REMOVE_COLUMN = NativeLibrary.function("ma_world_remove_column", ADDRESS, JAVA_INT, JAVA_INT)
    }
}
