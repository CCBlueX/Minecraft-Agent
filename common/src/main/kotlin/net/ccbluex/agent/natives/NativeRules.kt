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
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * What a player may do with a block, and how many ticks longer a way through it counts.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class NativeBlockRule(
    val canEnter: Boolean = true,
    val canBreak: Boolean = true,
    val canReplace: Boolean = true,
    val cost: Float = 0f,
) {
    internal fun write(to: MemorySegment, offset: Long) {
        to.set(JAVA_FLOAT, offset, cost)
        booleanArrayOf(canEnter, canBreak, canReplace).forEachIndexed { index, value ->
            to.set(JAVA_BYTE, offset + Float.SIZE_BYTES + index, if (value) 1 else 0)
        }
    }

    internal companion object {
        const val SIZE = 8L
    }
}

/**
 * A [rule] for every block from [min] to [max].
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class NativeArea(val min: BlockPos, val max: BlockPos, val rule: NativeBlockRule) {
    internal fun write(to: MemorySegment, offset: Long) {
        intArrayOf(min.x, min.y, min.z, max.x, max.y, max.z).forEachIndexed { index, value ->
            to.set(JAVA_INT, offset + index * Int.SIZE_BYTES, value)
        }
        rule.write(to, offset + RULE)
    }

    internal companion object {
        const val RULE = 24L
        const val SIZE = RULE + NativeBlockRule.SIZE
    }
}

/**
 * What a host lets a player do: a rule for each state id of [registry], none for the game's own, and [areas].
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativeRules(
    registry: NativeRegistry,
    blocks: List<NativeBlockRule> = emptyList(),
    areas: List<NativeArea> = emptyList(),
) {
    internal val segment: MemorySegment = Arena.ofConfined().use { arena ->
        val blockTable = arena.allocate(NativeBlockRule.SIZE * blocks.size, ALIGNMENT)
        blocks.forEachIndexed { index, rule -> rule.write(blockTable, index * NativeBlockRule.SIZE) }
        val areaTable = arena.allocate(NativeArea.SIZE * areas.size, ALIGNMENT)
        areas.forEachIndexed { index, area -> area.write(areaTable, index * NativeArea.SIZE) }
        NativeRegistry.rules(registry.segment, blockTable, blocks.size, areaTable, areas.size)
    }

    private companion object {
        const val ALIGNMENT = 4L
    }
}
