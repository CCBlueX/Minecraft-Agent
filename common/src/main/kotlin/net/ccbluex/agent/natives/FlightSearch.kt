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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.flight.Acceleration
import net.ccbluex.agent.pathfinder.flight.FlyAbilities
import net.ccbluex.agent.pathfinder.glide.AirwaySearch
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.MotionTraits
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle
import net.ccbluex.agent.pathfinder.flight.Route as FlightRoute
import net.ccbluex.agent.pathfinder.flight.RouteSearch as FlightRouteSearch
import net.ccbluex.agent.pathfinder.glide.Route as GlideRoute
import net.ccbluex.agent.pathfinder.glide.RouteSearch as GlideRouteSearch

/**
 * A native search for the same route as [net.ccbluex.agent.pathfinder.flight.RouteSearch]; null while the
 * library is not loaded, or where only the JVM knows the blocks or the goal. [FlightSearch] itself needs the library to
 * load.
 *
 * @agent claude-opus-5-6
 */
internal fun createFlightSearch(
    terrain: Terrain,
    start: Vec3,
    goal: Destination,
    abilities: FlyAbilities,
    limits: Limits,
    traits: MotionTraits = MotionTraits.DEFAULT,
    fields: DistanceFields? = null,
    sliceNanos: Long = SlicedSearch.SLICE_NANOS,
): FlightSearch<FlightRoute>? {
    val begin = lines(terrain, traits, start, goal) { blocks, query, goals, out ->
        val with = allocate(FlightSearch.ABILITIES, PlayerState.ALIGNMENT)
        with.set(JAVA_DOUBLE, 0, abilities.horizontalSpeed)
        with.set(JAVA_DOUBLE, 8, abilities.verticalSpeed)
        with.set(JAVA_BYTE, 16, byte(abilities.control == Acceleration.DIRECT))
        val shared = (fields ?: DistanceFields.shared).segment
        FlightSearch.NEW_FLIGHT.invoke(blocks, shared, with, query, goals, out) as Int
    } ?: return null
    val inKotlin = { FlightRouteSearch(terrain, start, goal, abilities, limits) }
    return FlightSearch(limits, sliceNanos, inKotlin, begin) { _, points, canReach ->
        FlightRoute(start, points, canReach)
    }
}

/**
 * A native search for the same route as [net.ccbluex.agent.pathfinder.glide.AirwaySearch]; null where
 * [createFlightSearch] is. It stays on the way along [kept] unless another is clearly cheaper.
 *
 * @agent claude-opus-5-6
 */
internal fun createAirwaySearch(
    terrain: Terrain,
    start: Vec3,
    goal: Destination,
    clearance: Double,
    limits: Limits,
    traits: MotionTraits = MotionTraits.DEFAULT,
    fields: DistanceFields? = null,
    kept: List<Vec3> = emptyList(),
): FlightSearch<FlightRoute>? {
    val begin = lines(terrain, traits, start, goal) { blocks, query, goals, out ->
        val points = allocate(VECTOR * kept.size, PlayerState.ALIGNMENT)
        kept.forEachIndexed { index, point -> points.setVector(VECTOR * index, point) }
        val shared = (fields ?: DistanceFields.shared).segment
        FlightSearch.NEW_AIRWAY.invoke(blocks, shared, clearance, query, goals, points, kept.size, out) as Int
    } ?: return null
    val inKotlin = { AirwaySearch(terrain, start, goal, clearance, limits) }
    return FlightSearch(limits, SlicedSearch.SLICE_NANOS, inKotlin, begin) { _, points, canReach ->
        FlightRoute(start, points, canReach)
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun lines(
    terrain: Terrain,
    traits: MotionTraits,
    start: Vec3,
    goal: Destination,
    new: Arena.(MemorySegment, MemorySegment, MemorySegment, MemorySegment) -> Int,
): ((Arena, Int) -> MemorySegment)? {
    val blocks = blocks(terrain) ?: return null
    val native = SearchGoal.of(goal, start) ?: return null
    return { arena, maxNodes ->
        val query = arena.allocate(FlightSearch.QUERY, PlayerState.ALIGNMENT)
        query.setVector(0, start)
        query.set(JAVA_DOUBLE, 24, native.stageRange)
        query.set(JAVA_INT, 32, maxNodes)
        query.set(JAVA_INT, 36, native.count)
        val copy = blocks.toTerrain(arena, traits)
        create(Arena.ofAuto(), FlightSearch.FREE) { out -> arena.new(copy, query, native.write(arena), out) }
    }
}

/**
 * A native search for the same route as [net.ccbluex.agent.pathfinder.glide.RouteSearch]; null where
 * [createFlightSearch] is.
 *
 * @agent claude-opus-5-6
 */
internal fun createGlideSearch(
    terrain: Terrain,
    start: Vec3,
    goal: Vec3,
    radius: Double,
    abilities: GlideAbilities,
): FlightSearch<GlideRoute>? {
    val blocks = blocks(terrain) ?: return null
    val limits = Limits(
        Double.MAX_VALUE, visitedNodesPerSlice = FlightSearch.GLIDE_TICKS, maxComputeNanos = Long.MAX_VALUE,
    )
    val newKotlinSearch = { GlideRouteSearch(terrain, start, goal, radius, abilities) }
    val begin = { arena: Arena, _: Int ->
        val glide = arena.allocate(FlightSearch.GLIDE, PlayerState.ALIGNMENT)
        glide.setVector(0, start)
        glide.setVector(24, goal)
        glide.set(JAVA_DOUBLE, 48, radius)
        glide.set(JAVA_INT, 56, abilities.rockets.coerceAtLeast(0))
        glide.set(JAVA_INT, 60, abilities.rocketTicks.coerceAtLeast(0))
        glide.set(JAVA_INT, 64, abilities.glideTicks.coerceAtLeast(0))
        val copy = blocks.toTerrain(arena, abilities.motion)
        create(Arena.ofAuto(), FlightSearch.FREE) { out ->
            FlightSearch.NEW_GLIDE.invoke(copy, glide, abilities.motion.write(arena), out)
        }
    }
    return FlightSearch(limits, SlicedSearch.SLICE_NANOS, newKotlinSearch, begin) { flight, points, _ ->
        FlightSearch.landed(flight, start, points)
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun blocks(terrain: Terrain): SharedSnapshot? =
    (terrain.level as? SharedSnapshot)?.takeIf { NativeLibrary.isAvailable }

/**
 * A search of the native library for lines through the air; [begin] starts it and [route] reads what it found.
 *
 * @agent claude-opus-5-6
 */
internal class FlightSearch<T>(
    limits: Limits,
    sliceNanos: Long,
    newKotlinSearch: () -> Search<T>,
    private val begin: (arena: Arena, maxNodes: Int) -> MemorySegment,
    private val route: (flight: MemorySegment, points: List<Vec3>, canReach: Boolean) -> T,
) : SlicedSearch<T>(limits, sliceNanos, newKotlinSearch) {

    override val functions: Functions get() = FUNCTIONS

    /**
     * How the distance field of this search was computed; null when it needed none.
     */
    val report: FieldReport?
        get() = ask { segment ->
            Arena.ofConfined().use { arena ->
                val report = arena.allocate(FieldReport.SIZE, PlayerState.ALIGNMENT)
                val hasReport = NativeLibrary.check(REPORT.invoke(segment, report) as Int) != 0
                if (hasReport) FieldReport.read(report) else null
            }
        }

    override fun begin(arena: Arena): MemorySegment = begin(arena, maxNodes)

    override fun points(segment: MemorySegment): List<Vec3> =
        positions(POINTS, segment, JAVA_DOUBLE, MemorySegment::vector)

    override fun route(segment: MemorySegment, canReach: Boolean): T = route(segment, points(segment), canReach)

    companion object {
        const val GLIDE_TICKS = 200

        fun landed(flight: MemorySegment, start: Vec3, points: List<Vec3>): GlideRoute =
            Arena.ofConfined().use { arena ->
                val landing = arena.allocate(LANDING, PlayerState.ALIGNMENT)
                NativeLibrary.check(READ_LANDING.invoke(flight, landing) as Int)
                GlideRoute(
                    start, points, landing.vector(0), landing.get(JAVA_INT, 32), landing.get(JAVA_DOUBLE, 24),
                )
            }

        const val ABILITIES = 24L
        const val QUERY = 40L
        const val GLIDE = 72L
        private const val LANDING = 40L

        val NEW_FLIGHT =
            NativeLibrary.function("ma_flight_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS)
        val NEW_AIRWAY =
            NativeLibrary.function(
                "ma_airway_new", ADDRESS, ADDRESS, JAVA_DOUBLE, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS,
            )
        val NEW_GLIDE = NativeLibrary.function("ma_glide_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS)
        val FREE: MethodHandle = NativeLibrary.function("ma_flight_free", ADDRESS)
        private val FUNCTIONS = Functions(
            advance = NativeLibrary.function("ma_flight_advance", ADDRESS, JAVA_INT),
            stop = NativeLibrary.function("ma_flight_stop", ADDRESS),
            cancel = NativeLibrary.function("ma_flight_cancel", ADDRESS),
        )
        private val POINTS = NativeLibrary.function("ma_flight_points", ADDRESS, ADDRESS, JAVA_INT)
        private val REPORT = NativeLibrary.function("ma_flight_report", ADDRESS, ADDRESS)
        private val READ_LANDING = NativeLibrary.function("ma_flight_landing", ADDRESS, ADDRESS)
    }
}

/**
 * The bytes of a [Vec3] in native memory.
 */
internal const val VECTOR = 24L

/**
 * @agent claude-opus-5-6
 */
internal fun MemorySegment.vector(at: Long): Vec3 =
    Vec3(get(JAVA_DOUBLE, at), get(JAVA_DOUBLE, at + 8), get(JAVA_DOUBLE, at + 16))

/**
 * @agent claude-opus-5-6
 */
internal fun MemorySegment.setVector(at: Long, vector: Vec3) {
    set(JAVA_DOUBLE, at, vector.x)
    set(JAVA_DOUBLE, at + 8, vector.y)
    set(JAVA_DOUBLE, at + 16, vector.z)
}
