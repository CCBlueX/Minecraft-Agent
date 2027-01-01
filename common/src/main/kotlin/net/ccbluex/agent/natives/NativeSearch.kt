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
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle

/**
 * A walking route search of the native library over the blocks [terrain] copied.
 *
 * @agent claude-opus-5-6
 */
internal class NativeSearch private constructor(
    private val blocks: NativeSnapshot,
    private val goal: NativeGoal,
    private val terrain: Terrain,
    private val start: Vec3,
    private val abilities: WalkAbilities,
    private val limits: Limits,
) : Search<Route> {

    @Volatile
    private var segment: MemorySegment? = null

    @Volatile
    private var isCancelled = false
    private var computeNanos = 0L

    override fun advance(): Outcome<Route> {
        val began = System.nanoTime()
        val segment = segment ?: newSearch().also { segment = it }
        if (isCancelled) cancel()
        val status = call(ADVANCE, segment, limits.visitedNodesPerSlice)
        computeNanos += System.nanoTime() - began
        if (status != SEARCHING) return outcome(segment, status, Failure.TOO_COMPLEX)
        if (computeNanos <= limits.maxComputeNanos) return Outcome.Searching
        return outcome(segment, call(STOP, segment), Failure.TIMED_OUT)
    }

    override fun preview(): List<Vec3>? {
        val segment = segment ?: return null
        return Arena.ofConfined().use { arena ->
            var cells = MemorySegment.NULL
            var count = call(PREVIEW, segment, cells, 0)
            if (count > 0) {
                cells = arena.allocate(JAVA_INT, count * 3L)
                count = count.coerceAtMost(call(PREVIEW, segment, cells, count))
            }
            List(count) { Vec3.atBottomCenterOf(cells.blockPos(it * BLOCK_POS)) }.ifEmpty { null }
        }
    }

    override fun cancel() {
        isCancelled = true
        segment?.let { call(CANCEL, it) }
    }

    private fun newSearch(): MemorySegment = Arena.ofConfined().use { arena ->
        val native = terrain(arena)
        val with = NativeAbilities(arena, abilities, terrain.canOpenDoors, blocks)
        val from = arena.allocateFrom(JAVA_DOUBLE, start.x, start.y, start.z)
        create(Arena.ofAuto(), FREE) { out ->
            NEW.invoke(
                native, with.numbers, with.traits, with.breakTicks, with.breakCount, with.cells, from,
                goal.write(arena), goal.count, goal.stageRange, limits.maxVisitedNodes, out,
            )
        }
    }

    private fun terrain(arena: Arena): MemorySegment = blocks.toNative().use { region ->
        create(arena, FREE_TERRAIN) { out ->
            NEW_TERRAIN.invoke(
                region.segment, blocks.registry.rules, (if (terrain.canOpenDoors) 1 else 0).toByte(),
                (if (abilities.canSprint) 1 else 0).toByte(), out,
            )
        }
    }

    private fun outcome(segment: MemorySegment, status: Int, tooMuch: Failure): Outcome<Route> = when (status) {
        FOUND, CLOSEST -> Outcome.Found(Route(start, readSteps(segment), canReach = status == FOUND, abilities))
        ALREADY_THERE -> Outcome.AlreadyThere
        TOO_COMPLEX -> Outcome.Failed(tooMuch)
        else -> Outcome.Failed(Failure.NO_PATH)
    }

    companion object {
        private const val SEARCHING = 0
        private const val FOUND = 1
        private const val CLOSEST = 2
        private const val ALREADY_THERE = 3
        private const val TOO_COMPLEX = 5

        /**
         * A native search for the same route as [net.ccbluex.agent.pathfinder.walk.RouteSearch]; null without the
         * library, or where only the JVM knows the blocks or the goal.
         */
        fun orNull(
            terrain: Terrain,
            start: Vec3,
            goal: Destination,
            abilities: WalkAbilities,
            limits: Limits,
        ): Search<Route>? {
            val blocks = terrain.level as? NativeSnapshot ?: return null
            if (!NativeLibrary.isAvailable) return null
            val native = NativeGoal.of(goal, start) ?: return null
            return NativeSearch(blocks, native, terrain, start, abilities, limits)
        }

        private fun call(function: MethodHandle, segment: MemorySegment): Int =
            NativeLibrary.check(function.invoke(segment) as Int)

        private fun call(function: MethodHandle, segment: MemorySegment, nodes: Int): Int =
            NativeLibrary.check(function.invoke(segment, nodes) as Int)

        private fun call(function: MethodHandle, segment: MemorySegment, cells: MemorySegment, count: Int): Int =
            NativeLibrary.check(function.invoke(segment, cells, count) as Int)

        private val NEW_TERRAIN =
            NativeLibrary.function("ma_terrain_new", ADDRESS, ADDRESS, JAVA_BYTE, JAVA_BYTE, ADDRESS)
        private val FREE_TERRAIN = NativeLibrary.function("ma_terrain_free", ADDRESS)
        private val NEW = NativeLibrary.function(
            "ma_search_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT,
            JAVA_DOUBLE, JAVA_INT, ADDRESS,
        )
        private val FREE = NativeLibrary.function("ma_search_free", ADDRESS)
        private val ADVANCE = NativeLibrary.function("ma_search_advance", ADDRESS, JAVA_INT)
        private val STOP = NativeLibrary.function("ma_search_stop", ADDRESS)
        private val CANCEL = NativeLibrary.function("ma_search_cancel", ADDRESS)
        private val PREVIEW = NativeLibrary.function("ma_search_preview", ADDRESS, ADDRESS, JAVA_INT)
    }
}

/**
 * The bytes of a [BlockPos] in native memory.
 */
internal const val BLOCK_POS = 12L

/**
 * @agent claude-opus-5-6
 */
internal fun MemorySegment.blockPos(at: Long): BlockPos =
    BlockPos(get(JAVA_INT, at), get(JAVA_INT, at + 4), get(JAVA_INT, at + 8))
