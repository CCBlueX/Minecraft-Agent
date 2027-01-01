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

import it.unimi.dsi.fastutil.longs.LongSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * What a walker may do, as the native library reads it.
 *
 * @agent claude-opus-5-6
 */
internal class NativeAbilities(arena: Arena, abilities: WalkAbilities, canOpenDoors: Boolean, ticks: FloatArray) {

    val numbers: MemorySegment = arena.allocate(SIZE, NativePlayer.ALIGNMENT)
    val traits: MemorySegment = abilities.motion.toNative(abilities.canSprint).write(arena)
    val breakCount = ticks.size
    val breakTicks: MemorySegment
    val cells: MemorySegment

    init {
        numbers.set(JAVA_DOUBLE, 0, abilities.bridgeTicks)
        numbers.set(JAVA_FLOAT, 8, abilities.health)
        val sets = listOf(abilities.avoid, abilities.unbreakable, abilities.reserved).map(LongSet::toLongArray)
        intArrayOf(
            abilities.safeFall, abilities.waterFall, abilities.air,
            if (abilities.canPlace) abilities.placeableBlocks else 0,
            *sets.map(LongArray::size).toIntArray(),
        ).forEachIndexed { index, number -> numbers.set(JAVA_INT, 12L + index * Int.SIZE_BYTES, number) }
        booleanArrayOf(
            abilities.safeBridges, abilities.canParkour, abilities.riskyJumps, abilities.canSprint, canOpenDoors,
            abilities.jumpClimbs,
        ).forEachIndexed { index, flag -> numbers.set(JAVA_BYTE, 40L + index, if (flag) 1 else 0) }

        breakTicks = arena.allocateFrom(JAVA_FLOAT, *ticks)

        cells = arena.allocate(JAVA_INT, sets.sumOf(LongArray::size) * 3L)
        sets.flatMap(LongArray::asIterable).forEachIndexed { index, packed ->
            val pos = BlockPos.of(packed)
            intArrayOf(pos.x, pos.y, pos.z).forEachIndexed { axis, at ->
                cells.setAtIndex(JAVA_INT, index * 3L + axis, at)
            }
        }
    }

    private companion object {
        const val SIZE = 48L
    }
}

/**
 * How long each block state takes to break, for the library; empty where nothing may be broken.
 *
 * @agent claude-opus-5-6
 */
internal fun NativeSnapshot.breakTicks(abilities: WalkAbilities): FloatArray {
    if (!abilities.canBreak) return FloatArray(0)
    val ticks = FloatArray(stateCount) { Float.POSITIVE_INFINITY }
    for (id in stateIds().stream()) ticks[id] = abilities.breakTicks.applyAsDouble(stateById(id)).toFloat()
    return ticks
}

private const val SPRINT = 1.0 + 0.3f

/**
 * @agent claude-opus-5-6
 */
internal fun MotionTraits.toNative(canSprint: Boolean) = NativeTraits(
    walkingSpeed = walkingSpeed,
    sprintingSpeed = (walkingSpeed * SPRINT).toFloat(),
    jumpStrength = jumpStrength,
    jumpBoost = jumpBoostPower,
    canSprint = canSprint,
)
