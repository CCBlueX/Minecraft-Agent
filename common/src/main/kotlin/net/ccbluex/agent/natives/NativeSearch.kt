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
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.RouteSearch
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * A native search for the same route as [net.ccbluex.agent.pathfinder.walk.RouteSearch]; null while the library is not
 * loaded, or where only the JVM knows the blocks or the goal. [NativeSearch] itself needs the library to load.
 *
 * @agent claude-opus-5-6
 */
internal fun nativeSearch(
    terrain: Terrain,
    start: Vec3,
    goal: Destination,
    abilities: WalkAbilities,
    limits: Limits,
    sliceNanos: Long = SlicedSearch.SLICE_NANOS,
): Search<Route>? {
    if (!NativeLibrary.isAvailable) return null
    val blocks = terrain.level as? NativeSnapshot ?: return null
    val native = NativeGoal.of(goal, start) ?: return null
    val newKotlinSearch = { RouteSearch(terrain, start, goal, abilities, limits) }
    return NativeSearch(blocks, native, terrain, start, abilities, limits, sliceNanos, newKotlinSearch)
}

/**
 * A walking route search of the native library over the blocks [terrain] copied.
 *
 * @agent claude-opus-5-6
 */
internal class NativeSearch(
    private val blocks: NativeSnapshot,
    private val goal: NativeGoal,
    private val terrain: Terrain,
    private val start: Vec3,
    private val abilities: WalkAbilities,
    limits: Limits,
    sliceNanos: Long,
    newKotlinSearch: () -> Search<Route>,
) : SlicedSearch<Route>(limits, sliceNanos, newKotlinSearch) {

    override val functions: Functions get() = FUNCTIONS

    override fun begin(arena: Arena): MemorySegment {
        val native = blocks.toTerrain(arena, terrain.canOpenDoors, abilities.canSprint)
        val with = NativeAbilities(arena, abilities, terrain.canOpenDoors, blocks.breakTicks(abilities))
        val from = arena.allocateFrom(JAVA_DOUBLE, start.x, start.y, start.z)
        return create(Arena.ofAuto(), FREE) { out ->
            NEW.invoke(
                native, with.numbers, with.traits, with.breakTicks, with.breakCount, with.cells, from,
                goal.write(arena), goal.count, goal.stageRange, maxNodes, out,
            )
        }
    }

    override fun points(segment: MemorySegment): List<Vec3> =
        positions(PREVIEW, segment, JAVA_INT) { Vec3.atBottomCenterOf(blockPos(it)) }

    override fun route(segment: MemorySegment, canReach: Boolean): Route =
        Route(start, readSteps(segment), canReach, abilities)

    private companion object {
        val NEW = NativeLibrary.function(
            "ma_search_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT,
            JAVA_DOUBLE, JAVA_INT, ADDRESS,
        )
        val FREE = NativeLibrary.function("ma_search_free", ADDRESS)
        val PREVIEW = NativeLibrary.function("ma_search_preview", ADDRESS, ADDRESS, JAVA_INT)
        val FUNCTIONS = Functions(
            advance = NativeLibrary.function("ma_search_advance", ADDRESS, JAVA_INT),
            stop = NativeLibrary.function("ma_search_stop", ADDRESS),
            cancel = NativeLibrary.function("ma_search_cancel", ADDRESS),
        )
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

/**
 * @agent claude-opus-5-6
 */
internal fun MemorySegment.setBlockPos(at: Long, pos: BlockPos) {
    set(JAVA_INT, at, pos.x)
    set(JAVA_INT, at + 4, pos.y)
    set(JAVA_INT, at + 8, pos.z)
}
