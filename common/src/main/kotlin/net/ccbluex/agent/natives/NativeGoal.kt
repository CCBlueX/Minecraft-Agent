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
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.StageDestination
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * A goal the native library knows, and the length of a stage on the way there.
 *
 * @agent claude-opus-5-6
 */
internal class NativeGoal private constructor(
    private val blocks: Collection<BlockPos>,
    private val near: NearDestination?,
    val stageRange: Double,
) {

    val count: Int get() = blocks.size + if (near == null) 0 else 1

    fun write(arena: Arena): MemorySegment {
        val goals = arena.allocate(SIZE * count, NativePlayer.ALIGNMENT)
        blocks.forEachIndexed { index, pos ->
            goals.set(JAVA_INT, index * SIZE + 32, pos.x)
            goals.set(JAVA_INT, index * SIZE + 36, pos.y)
            goals.set(JAVA_INT, index * SIZE + 40, pos.z)
        }
        near?.let { near ->
            val at = blocks.size * SIZE
            goals.set(JAVA_DOUBLE, at, near.center.x)
            goals.set(JAVA_DOUBLE, at + 8, near.center.y)
            goals.set(JAVA_DOUBLE, at + 16, near.center.z)
            goals.set(JAVA_DOUBLE, at + 24, near.radius)
            goals.set(JAVA_INT, at + 56, NEAR)
        }
        return goals
    }

    companion object {
        private const val SIZE = 64L
        private const val NEAR = 1

        /**
         * The same goal for a search from [start]; null for one only the JVM can decide.
         */
        fun of(goal: Destination, start: Vec3): NativeGoal? = when (goal) {
            is BlockDestination -> NativeGoal(goal.positions, null, Double.NaN)
            is NearDestination -> NativeGoal(emptyList(), goal, Double.NaN)
            is StageDestination -> of(goal.goal, start)?.takeIf { goal.start == start && it.stageRange.isNaN() }
                ?.let { NativeGoal(it.blocks, it.near, goal.range) }

            else -> null
        }
    }
}
