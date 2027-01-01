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
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle
import net.ccbluex.agent.pathfinder.flight.Route as FlightRoute
import net.ccbluex.agent.pathfinder.glide.Route as GlideRoute

/**
 * A search of the native library for lines through the air; [begin] starts it and [route] reads what it found.
 *
 * @agent claude-opus-5-6
 */
internal class NativeFlight<T> private constructor(
    private val limits: Limits,
    private val begin: (arena: Arena) -> MemorySegment,
    private val route: (flight: MemorySegment, points: List<Vec3>, canReach: Boolean) -> T,
) : Search<T> {

    @Volatile
    private var segment: MemorySegment? = null

    @Volatile
    private var isCancelled = false
    private var computeNanos = 0L

    /**
     * How the distance field of this search was computed; null when it needed none.
     */
    val report: FieldReport?
        get() = Arena.ofConfined().use { arena ->
            val report = arena.allocate(FieldReport.SIZE, NativePlayer.ALIGNMENT)
            val segment = segment ?: return null
            if (NativeLibrary.check(REPORT.invoke(segment, report) as Int) == 0) null else FieldReport.read(report)
        }

    override fun advance(): Outcome<T> {
        val began = System.nanoTime()
        val segment = segment ?: Arena.ofConfined().use(begin).also { segment = it }
        if (isCancelled) cancel()
        val status = NativeLibrary.check(ADVANCE.invoke(segment, limits.visitedNodesPerSlice) as Int)
        computeNanos += System.nanoTime() - began
        if (status != SEARCHING) return outcome(segment, status, Failure.TOO_COMPLEX)
        if (computeNanos <= limits.maxComputeNanos) return Outcome.Searching
        return outcome(segment, NativeLibrary.check(STOP.invoke(segment) as Int), Failure.TIMED_OUT)
    }

    override fun preview(): List<Vec3>? = segment?.let(::points)?.ifEmpty { null }

    override fun cancel() {
        isCancelled = true
        segment?.let { NativeLibrary.check(CANCEL.invoke(it) as Int) }
    }

    private fun points(segment: MemorySegment): List<Vec3> = Arena.ofConfined().use { arena ->
        var points = MemorySegment.NULL
        var count = NativeLibrary.check(POINTS.invoke(segment, points, 0) as Int)
        if (count > 0) {
            points = arena.allocate(JAVA_DOUBLE, count * 3L)
            count = count.coerceAtMost(NativeLibrary.check(POINTS.invoke(segment, points, count) as Int))
        }
        List(count) { points.vector(it * VECTOR) }
    }

    private fun outcome(segment: MemorySegment, status: Int, tooMuch: Failure): Outcome<T> = when (status) {
        FOUND, CLOSEST -> Outcome.Found(route(segment, points(segment), status == FOUND))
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
        private const val GLIDE_TICKS = 200

        /**
         * A native search for the same route as [net.ccbluex.agent.pathfinder.flight.RouteSearch]; null without the
         * library, or where only the JVM knows the blocks or the goal.
         */
        fun flightOrNull(
            terrain: Terrain,
            start: Vec3,
            goal: Destination,
            abilities: FlyAbilities,
            limits: Limits,
            fields: NativeFields? = null,
        ): NativeFlight<FlightRoute>? = lines(terrain, start, goal, limits) { blocks, query, goals, out ->
            val with = allocate(ABILITIES, NativePlayer.ALIGNMENT)
            with.set(JAVA_DOUBLE, 0, abilities.horizontalSpeed)
            with.set(JAVA_DOUBLE, 8, abilities.verticalSpeed)
            with.set(JAVA_BYTE, 16, byte(abilities.control == Acceleration.DIRECT))
            NEW_FLIGHT.invoke(blocks, (fields ?: NativeFields.shared).segment, with, query, goals, out) as Int
        }

        /**
         * A native search for the same route as [net.ccbluex.agent.pathfinder.glide.AirwaySearch]; null where
         * [flightOrNull] is.
         */
        fun airwayOrNull(
            terrain: Terrain,
            start: Vec3,
            goal: Destination,
            clearance: Double,
            limits: Limits,
            fields: NativeFields? = null,
        ): NativeFlight<FlightRoute>? = lines(terrain, start, goal, limits) { blocks, query, goals, out ->
            NEW_AIRWAY.invoke(blocks, (fields ?: NativeFields.shared).segment, clearance, query, goals, out) as Int
        }

        private fun lines(
            terrain: Terrain,
            start: Vec3,
            goal: Destination,
            limits: Limits,
            new: Arena.(MemorySegment, MemorySegment, MemorySegment, MemorySegment) -> Int,
        ): NativeFlight<FlightRoute>? {
            val blocks = blocks(terrain) ?: return null
            val native = NativeGoal.of(goal, start) ?: return null
            val begin = { arena: Arena ->
                val query = arena.allocate(QUERY, NativePlayer.ALIGNMENT)
                query.setVector(0, start)
                query.set(JAVA_DOUBLE, 24, native.stageRange)
                query.set(JAVA_INT, 32, limits.maxVisitedNodes)
                query.set(JAVA_INT, 36, native.count)
                val copy = blocks.toTerrain(arena)
                create(Arena.ofAuto(), FREE) { out -> arena.new(copy, query, native.write(arena), out) }
            }
            return NativeFlight(limits, begin) { _, points, canReach -> FlightRoute(start, points, canReach) }
        }

        /**
         * A native search for the same route as [net.ccbluex.agent.pathfinder.glide.RouteSearch]; null where
         * [flightOrNull] is.
         */
        fun glideOrNull(
            terrain: Terrain,
            start: Vec3,
            goal: Vec3,
            radius: Double,
            abilities: GlideAbilities,
        ): NativeFlight<GlideRoute>? {
            val blocks = blocks(terrain) ?: return null
            val limits = Limits(
                Double.MAX_VALUE, visitedNodesPerSlice = GLIDE_TICKS, maxComputeNanos = Long.MAX_VALUE,
            )
            val begin = { arena: Arena ->
                val glide = arena.allocate(GLIDE, NativePlayer.ALIGNMENT)
                glide.setVector(0, start)
                glide.setVector(24, goal)
                glide.set(JAVA_DOUBLE, 48, radius)
                glide.set(JAVA_INT, 56, abilities.rockets)
                glide.set(JAVA_INT, 60, abilities.rocketTicks)
                glide.set(JAVA_INT, 64, abilities.glideTicks)
                val copy = blocks.toTerrain(arena)
                create(Arena.ofAuto(), FREE) { out -> NEW_GLIDE.invoke(copy, glide, out) }
            }
            return NativeFlight(limits, begin) { flight, points, _ -> landed(flight, start, points) }
        }

        private fun landed(flight: MemorySegment, start: Vec3, points: List<Vec3>): GlideRoute =
            Arena.ofConfined().use { arena ->
                val landing = arena.allocate(LANDING, NativePlayer.ALIGNMENT)
                NativeLibrary.check(READ_LANDING.invoke(flight, landing) as Int)
                GlideRoute(
                    start, points, landing.vector(0), landing.get(JAVA_INT, 32), landing.get(JAVA_DOUBLE, 24),
                )
            }

        private fun blocks(terrain: Terrain): NativeSnapshot? =
            (terrain.level as? NativeSnapshot)?.takeIf { NativeLibrary.isAvailable }

        private const val ABILITIES = 24L
        private const val QUERY = 40L
        private const val GLIDE = 72L
        private const val LANDING = 40L

        private val NEW_FLIGHT =
            NativeLibrary.function("ma_flight_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS)
        private val NEW_AIRWAY =
            NativeLibrary.function("ma_airway_new", ADDRESS, ADDRESS, JAVA_DOUBLE, ADDRESS, ADDRESS, ADDRESS)
        private val NEW_GLIDE = NativeLibrary.function("ma_glide_new", ADDRESS, ADDRESS, ADDRESS)
        private val FREE: MethodHandle = NativeLibrary.function("ma_flight_free", ADDRESS)
        private val ADVANCE = NativeLibrary.function("ma_flight_advance", ADDRESS, JAVA_INT)
        private val STOP = NativeLibrary.function("ma_flight_stop", ADDRESS)
        private val CANCEL = NativeLibrary.function("ma_flight_cancel", ADDRESS)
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
