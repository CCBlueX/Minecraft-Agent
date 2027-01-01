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

/**
 * These steps as [readSteps] reads them.
 *
 * @agent claude-opus-5-6
 */
internal fun List<Step>.write(arena: Arena): MemorySegment =
    arena.allocate(size * STEP, NativePlayer.ALIGNMENT).also { to ->
        forEachIndexed { index, step -> step.write(to.asSlice(index * STEP, STEP)) }
    }

/**
 * The blocks these steps break, place and open, step by step.
 *
 * @agent claude-opus-5-6
 */
internal fun List<Step>.changedBlocks(): List<BlockPos> = flatMap { it.breaks + it.places + it.opens }

/**
 * @agent claude-opus-5-6
 */
private fun Step.write(to: MemorySegment) {
    to.setVec3(0, feet)
    to.set(JAVA_DOUBLE, 24, cost)
    to.setBlockPos(88, from)
    to.setBlockPos(100, this.to)
    to.set(JAVA_SHORT, 124, breaks.size.toShort())
    to.set(JAVA_SHORT, 126, places.size.toShort())
    to.set(JAVA_SHORT, 128, opens.size.toShort())
    to.set(JAVA_BYTE, 130, move.ordinal.toByte())
    var flags = 0
    if (shift) flags = flags or SHIFT
    if (edge) flags = flags or EDGE
    if (isUnderWater) flags = flags or UNDER_WATER
    jump?.let {
        flags = flags or HAS_JUMP or if (it.jumps) JUMPS else 0
        to.setVec3(32, it.runUp)
        to.setVec3(56, it.aim)
        to.set(JAVA_DOUBLE, 80, it.margin)
        to.set(JAVA_INT, 112, it.takeoff)
        to.set(JAVA_INT, 116, it.airTicks)
        to.set(JAVA_INT, 120, it.hops)
    }
    to.set(JAVA_BYTE, 131, flags.toByte())
}

/**
 * @agent claude-opus-5-6
 */
private fun MemorySegment.setVec3(at: Long, value: Vec3) {
    set(JAVA_DOUBLE, at, value.x)
    set(JAVA_DOUBLE, at + 8, value.y)
    set(JAVA_DOUBLE, at + 16, value.z)
}
