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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.walk.Jump
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Step
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT

private val STEPS =
    NativeLibrary.function("ma_search_steps", ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS)
private const val STEP = 136L
private const val SHIFT = 1
private const val EDGE = 2
private const val UNDER_WATER = 4
private const val HAS_JUMP = 8
private const val JUMPS = 16

/**
 * The steps of the route the native search [segment] found.
 *
 * @agent claude-opus-5-6
 */
internal fun readSteps(segment: MemorySegment): List<Step> = Arena.ofConfined().use { arena ->
    val cellCount = arena.allocate(JAVA_INT)
    fun read(steps: MemorySegment, count: Int, cells: MemorySegment): Int = NativeLibrary.check(
        STEPS.invoke(segment, steps, count, cells, (cells.byteSize() / BLOCK_POS).toInt(), cellCount) as Int,
    )

    val count = read(MemorySegment.NULL, 0, MemorySegment.NULL)
    val steps = arena.allocate(count * STEP, NativePlayer.ALIGNMENT)
    val cells = arena.allocate(cellCount.get(JAVA_INT, 0) * BLOCK_POS, JAVA_INT.byteAlignment())
    read(steps, count, cells)

    var cell = 0
    fun cells(count: Int): List<BlockPos> = List(count) { cells.blockPos(cell++ * BLOCK_POS) }
    List(count) { readStep(steps.asSlice(it * STEP, STEP), ::cells) }
}

/**
 * @agent claude-opus-5-6
 */
private fun readStep(from: MemorySegment, cells: (count: Int) -> List<BlockPos>): Step {
    val flags = from.get(JAVA_BYTE, 131).toInt()
    return Step(
        from = from.blockPos(88),
        to = from.blockPos(100),
        move = Move.entries[from.get(JAVA_BYTE, 130).toInt()],
        feet = from.vec3(0),
        breaks = cells(from.get(JAVA_SHORT, 124).toInt()),
        places = cells(from.get(JAVA_SHORT, 126).toInt()),
        opens = cells(from.get(JAVA_SHORT, 128).toInt()),
        cost = from.get(JAVA_DOUBLE, 24),
        shift = flags and SHIFT != 0,
        edge = flags and EDGE != 0,
        isUnderWater = flags and UNDER_WATER != 0,
        jump = if (flags and HAS_JUMP != 0) readJump(from, flags and JUMPS != 0) else null,
    )
}

/**
 * @agent claude-opus-5-6
 */
private fun readJump(from: MemorySegment, jumps: Boolean) = Jump(
    runUp = from.vec3(32),
    takeoff = from.get(JAVA_INT, 112),
    jumps = jumps,
    airTicks = from.get(JAVA_INT, 116),
    margin = from.get(JAVA_DOUBLE, 80),
    hops = from.get(JAVA_INT, 120),
    aim = from.vec3(56),
)

/**
 * @agent claude-opus-5-6
 */
private fun MemorySegment.vec3(at: Long): Vec3 =
    Vec3(get(JAVA_DOUBLE, at), get(JAVA_DOUBLE, at + 8), get(JAVA_DOUBLE, at + 16))
