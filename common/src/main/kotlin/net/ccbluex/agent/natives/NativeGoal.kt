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
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.StageDestination
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * A goal the native library knows, and the length of a stage on the way there.
 *
 * @agent claude-opus-5-6
 */
internal class NativeGoal private constructor(
    private val goal: Destination,
    val count: Int,
    val stageRange: Double = Double.NaN,
) {

    fun write(arena: Arena): MemorySegment {
        val goals = arena.allocate(SIZE * count, NativePlayer.ALIGNMENT)
        when (goal) {
            is BlockDestination -> goal.positions.forEachIndexed { index, pos ->
                goals.asSlice(index * SIZE + 32).copyFrom(ints(pos.x, pos.y, pos.z))
            }

            is NearDestination -> {
                val center = goal.center
                goals.copyFrom(MemorySegment.ofArray(doubleArrayOf(center.x, center.y, center.z, goal.radius)))
                goals.set(JAVA_INT, 56, NEAR)
            }

            is BoxDestination -> {
                val cells = goal.cells
                goals.asSlice(32).copyFrom(
                    ints(cells.minX, cells.minY, cells.minZ, cells.maxX, cells.maxY, cells.maxZ, CUBOID),
                )
            }

            else -> error("$goal")
        }
        return goals
    }

    private fun ints(vararg values: Int): MemorySegment = MemorySegment.ofArray(values)

    companion object {
        private const val SIZE = 64L
        private const val NEAR = 1
        private const val CUBOID = 2

        /**
         * The same goal for a search from [start]; null for one only the JVM can decide.
         */
        fun of(goal: Destination, start: Vec3): NativeGoal? = when (goal) {
            is BlockDestination -> NativeGoal(goal, goal.positions.size)
            is NearDestination -> NativeGoal(goal, 1)
            is BoxDestination -> NativeGoal(goal, 1).takeUnless { goal.cells.isEmpty }
            is StageDestination -> of(goal.goal, start)?.takeIf { goal.start == start && it.stageRange.isNaN() }
                ?.let { NativeGoal(it.goal, it.count, goal.range) }

            else -> null
        }
    }
}
