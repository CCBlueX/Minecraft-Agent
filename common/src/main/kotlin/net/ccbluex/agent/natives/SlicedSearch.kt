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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import java.lang.foreign.Arena
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.invoke.MethodHandle
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * A search of the native library over the blocks it copied, at work for [sliceNanos] each time it is advanced. The
 * search of [newKotlinSearch] goes on when the library fails.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public abstract class SlicedSearch<T> internal constructor(
    limits: Limits,
    private val sliceNanos: Long,
    private val newKotlinSearch: () -> Search<T>,
) : Search<T> {

    /**
     * What the library calls the steps of one kind of search.
     *
     * @agent claude-opus-5-6
     */
    internal class Functions(val advance: MethodHandle, val stop: MethodHandle, val cancel: MethodHandle)

    internal abstract val functions: Functions
    internal val maxNodes: Int = max(0, limits.maxVisitedNodes)
    private val nodes = max(1, limits.visitedNodesPerSlice)
    private val maxComputeNanos = limits.maxComputeNanos

    @Volatile
    private var segment: MemorySegment? = null

    @Volatile
    private var isCancelled = false

    /**
     * The search in Kotlin that took over when the library failed.
     */
    @Volatile
    private var kotlinSearch: Search<T>? = null
    private var computeNanos = 0L

    override val readsAhead: Boolean get() = kotlinSearch == null

    /**
     * Starts the search in the library; what it only reads for that goes into [arena].
     */
    internal abstract fun begin(arena: Arena): MemorySegment

    /**
     * The feet positions of the route found, or of the best one so far.
     */
    internal abstract fun points(segment: MemorySegment): List<Vec3>

    internal abstract fun route(segment: MemorySegment, canReach: Boolean): T

    override fun advance(): Outcome<T> =
        kotlinSearch?.advance() ?: nativeOrNull(::advanceNative) ?: takeOver().advance()

    private fun takeOver(): Search<T> = newKotlinSearch().also {
        kotlinSearch = it
        if (isCancelled) it.cancel()
    }

    private fun advanceNative(): Outcome<T> {
        val began = System.nanoTime()
        val segment = segment ?: Arena.ofConfined().use(::begin).also { segment = it }
        if (isCancelled) call(functions.cancel, segment)
        do {
            val status = call(functions.advance, segment, nodes)
            if (status != SEARCHING) return outcome(segment, status, Failure.TOO_COMPLEX)
            val nanos = System.nanoTime() - began
            if (computeNanos + nanos > maxComputeNanos) {
                return outcome(segment, call(functions.stop, segment), Failure.TIMED_OUT)
            }
        } while (nanos < sliceNanos)
        computeNanos += System.nanoTime() - began
        return Outcome.Searching
    }

    override fun preview(): List<Vec3>? {
        kotlinSearch?.let { return it.preview() }
        return ask { points(it).ifEmpty { null } }
    }

    override fun cancel() {
        isCancelled = true
        ask { call(functions.cancel, it) }
        kotlinSearch?.cancel()
    }

    /**
     * What the search in the library answers, or null before it began or when the library fails.
     */
    internal fun <A : Any> ask(call: (segment: MemorySegment) -> A?): A? = segment?.let { nativeOrNull { call(it) } }

    private fun outcome(segment: MemorySegment, status: Int, tooMuch: Failure): Outcome<T> = when (status) {
        FOUND, CLOSEST -> Outcome.Found(route(segment, status == FOUND))
        ALREADY_THERE -> Outcome.AlreadyThere
        TOO_COMPLEX -> Outcome.Failed(tooMuch)
        else -> Outcome.Failed(Failure.NO_PATH)
    }

    internal companion object {
        val SLICE_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(40)

        private const val SEARCHING = 0
        private const val FOUND = 1
        private const val CLOSEST = 2
        private const val ALREADY_THERE = 3
        private const val TOO_COMPLEX = 5

        private fun call(function: MethodHandle, segment: MemorySegment): Int =
            NativeLibrary.check(function.invoke(segment) as Int)

        private fun call(function: MethodHandle, segment: MemorySegment, nodes: Int): Int =
            NativeLibrary.check(function.invoke(segment, nodes) as Int)

        private fun call(function: MethodHandle, segment: MemorySegment, to: MemorySegment, count: Int): Int =
            NativeLibrary.check(function.invoke(segment, to, count) as Int)

        /**
         * The positions [function] writes for the search [segment], three numbers of [number] each, read by [read].
         */
        fun positions(
            function: MethodHandle,
            segment: MemorySegment,
            number: MemoryLayout,
            read: MemorySegment.(at: Long) -> Vec3,
        ): List<Vec3> = Arena.ofConfined().use { arena ->
            var positions = MemorySegment.NULL
            var count = call(function, segment, positions, 0)
            if (count > 0) {
                positions = arena.allocate(number, count * 3L)
                count = count.coerceAtMost(call(function, segment, positions, count))
            }
            List(count) { positions.read(it * number.byteSize() * 3) }
        }
    }
}
