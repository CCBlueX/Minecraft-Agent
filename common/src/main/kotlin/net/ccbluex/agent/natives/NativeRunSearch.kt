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
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.LevelBlocks
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG

/**
 * How much a search may do: [ticks] simulated ones on [threads], 0 for every core. It looks for a way [starts] times
 * before it improves the best ones, again and again until [patience] rounds in a row find none quicker. The same
 * numbers give the same run on every machine. Its memory grows with [landings], the most it keeps per tick.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class NativeEffort(
    val ticks: Long,
    val threads: Int = 1,
    val seed: Long = 1,
    val maxTicks: Int = 2_000,
    val starts: Int = 3,
    val landings: Int = 300,
    val patience: Int = Int.MAX_VALUE,
) {
    internal fun write(arena: Arena): MemorySegment {
        val to = arena.allocate(SIZE, NativePlayer.ALIGNMENT)
        to.set(JAVA_LONG, 0, ticks)
        to.set(JAVA_LONG, 8, seed)
        intArrayOf(threads, maxTicks, landings, starts, patience).forEachIndexed { index, value ->
            to.set(JAVA_INT, 16L + index * Int.SIZE_BYTES, value)
        }
        return to
    }

    @InternalAgentApi
    public companion object {
        private const val SIZE = 40L

        /**
         * For a bot that thinks for seconds.
         */
        public val BRIEF: NativeEffort = NativeEffort(ticks = 20_000_000)

        /**
         * For a tool that thinks for minutes.
         */
        public val THOROUGH: NativeEffort =
            NativeEffort(ticks = 2_000_000_000, threads = 0, starts = 8, landings = 1_000)
    }
}

/**
 * The keys of a run, the player after each of them, and the [time] in ticks at which it enters the finish.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class NativeRun(val inputs: List<NativeInput>, val path: List<NativePlayer>, val time: Double)

/**
 * A native search for the fastest run along [course] over copied [blocks]; null while the library is not loaded, or
 * where only the JVM knows the blocks. It ends with the best run so far once [effort] or [maxComputeNanos] is spent.
 * [read] makes a run what the host works with, as [newKotlinSearch] finds it when the library fails. [rules] are those
 * of every block unless given.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun <T> nativeRun(
    blocks: LevelBlocks,
    traits: MotionTraits,
    course: NativeCourse,
    effort: NativeEffort = NativeEffort.BRIEF,
    rules: NativeRules? = null,
    maxComputeNanos: Long = Long.MAX_VALUE,
    newKotlinSearch: () -> Search<T>,
    read: (NativeRun) -> T,
): NativeRunSearch<T>? {
    val snapshot = (blocks as? NativeSnapshot)?.takeIf { NativeLibrary.isAvailable } ?: return null
    val limits = Limits(
        Double.MAX_VALUE, visitedNodesPerSlice = NativeRunSearch.TICKS_PER_CALL, maxComputeNanos = maxComputeNanos,
    )
    return NativeRunSearch(snapshot, traits, course, effort, rules, limits, newKotlinSearch, read)
}

/**
 * A search of the native library for the fastest run, on threads of its own from the first [advance] on. Any thread may
 * ask for [ticks] and the [best] run so far.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativeRunSearch<T> internal constructor(
    private val blocks: NativeSnapshot,
    private val traits: MotionTraits,
    course: NativeCourse,
    private val effort: NativeEffort,
    private val rules: NativeRules?,
    limits: Limits,
    newKotlinSearch: () -> Search<T>,
    private val read: (NativeRun) -> T,
) : SlicedSearch<T>(limits, SLICE_NANOS, newKotlinSearch) {

    /**
     * Written at once, as the player at the start moves on.
     */
    private val course = course.write(Arena.ofAuto())

    override val functions: Functions get() = FUNCTIONS

    /**
     * How many ticks were simulated so far.
     */
    public val ticks: Long
        get() = ask { segment ->
            Arena.ofConfined().use { arena ->
                val out = arena.allocate(JAVA_LONG)
                NativeLibrary.check(TICKS.invoke(segment, out) as Int)
                out.get(JAVA_LONG, 0)
            }
        } ?: 0

    /**
     * The best run so far, null without one.
     */
    public val best: T?
        get() = ask { best(it) }?.let(read)

    override fun begin(arena: Arena): MemorySegment {
        val terrain = blocks.toTerrain(arena, traits, rules = rules ?: blocks.registry.rules)
        return create(Arena.ofAuto(), FREE) { out ->
            NEW.invoke(terrain, traits.write(arena), course, effort.write(arena), out)
        }
    }

    override fun points(segment: MemorySegment): List<Vec3> = best(segment)?.path.orEmpty().map { it.pos }

    override fun route(segment: MemorySegment, canReach: Boolean): T =
        read(checkNotNull(best(segment)) { "A found run is the best one" })

    private fun best(segment: MemorySegment, capacity: Int = TYPICAL): NativeRun? = Arena.ofConfined().use { arena ->
        val time = arena.allocate(JAVA_DOUBLE)
        val inputs = arena.allocate(NativeInput.SIZE * capacity, NativePlayer.ALIGNMENT)
        val path = Arena.ofAuto().allocate(NativePlayer.SIZE * capacity, NativePlayer.ALIGNMENT)
        val count = NativeLibrary.check(BEST.invoke(segment, inputs, path, capacity, time) as Int)
        when {
            count == 0 -> null
            count > capacity -> best(segment, count)
            else -> NativeRun(
                List(count) { NativeInput.read(inputs, it * NativeInput.SIZE) },
                List(count) { NativePlayer(path.asSlice(it * NativePlayer.SIZE, NativePlayer.SIZE)) },
                time.get(JAVA_DOUBLE, 0),
            )
        }
    }

    internal companion object {
        const val TICKS_PER_CALL = 50_000
        private const val TYPICAL = 400

        private val NEW = NativeLibrary.function("ma_run_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS)
        private val FREE = NativeLibrary.function("ma_run_free", ADDRESS)
        private val TICKS = NativeLibrary.function("ma_run_ticks", ADDRESS, ADDRESS)
        private val BEST = NativeLibrary.function("ma_run_best", ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS)
        private val FUNCTIONS = Functions(
            advance = NativeLibrary.function("ma_run_advance", ADDRESS, JAVA_INT),
            stop = NativeLibrary.function("ma_run_stop", ADDRESS),
            cancel = NativeLibrary.function("ma_run_cancel", ADDRESS),
        )
    }
}
