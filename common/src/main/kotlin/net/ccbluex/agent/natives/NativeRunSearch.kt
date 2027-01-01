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
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Outcome
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG

/**
 * How much a search may do: [ticks] simulated ones on [threads], 0 for every core. It looks for a way [starts] times
 * before it improves the best ones, again and again. The same numbers give the same run on every machine. Its memory
 * grows with [landings], the most it keeps per tick.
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
) {
    internal fun write(arena: Arena): MemorySegment {
        val to = arena.allocate(SIZE, NativePlayer.ALIGNMENT)
        to.set(JAVA_LONG, 0, ticks)
        to.set(JAVA_LONG, 8, seed)
        intArrayOf(threads, maxTicks, landings, starts).forEachIndexed { index, value ->
            to.set(JAVA_INT, 16L + index * Int.SIZE_BYTES, value)
        }
        return to
    }

    @InternalAgentApi
    public companion object {
        private const val SIZE = 32L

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
 * Looks for the fastest run over the copied [NativeSnapshot]. Any thread may ask for [ticks] and the [best] run so
 * far, or [cancel], while another one searches.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativeRunSearch(
    blocks: NativeSnapshot,
    traits: NativeTraits,
    course: NativeCourse,
    rules: NativeRules = blocks.registry.rules,
) {
    private val segment: MemorySegment = Arena.ofConfined().use { arena ->
        val terrain = blocks.toTerrain(arena, canSprint = traits.canSprint, rules = rules)
        create(Arena.ofAuto(), FREE) { out -> NEW.invoke(terrain, traits.write(arena), course.write(arena), out) }
    }

    /**
     * How many ticks were simulated so far.
     */
    public val ticks: Long
        get() = Arena.ofConfined().use { arena ->
            val out = arena.allocate(JAVA_LONG)
            NativeLibrary.check(TICKS.invoke(segment, out) as Int)
            out.get(JAVA_LONG, 0)
        }

    /**
     * Searches on this thread until [effort] is spent or [cancel] is called. A later call goes on from the best run,
     * with another seed on other ways.
     */
    public fun search(effort: NativeEffort): Outcome<NativeRun> {
        val status = Arena.ofConfined().use { arena ->
            NativeLibrary.check(SEARCH.invoke(segment, effort.write(arena)) as Int)
        }
        return when (status) {
            FOUND -> Outcome.Found(checkNotNull(best()) { "A found run is the best one" })
            ALREADY_THERE -> Outcome.AlreadyThere
            TOO_COMPLEX -> Outcome.Failed(Failure.TOO_COMPLEX)
            else -> Outcome.Failed(Failure.NO_PATH)
        }
    }

    public fun best(): NativeRun? = best(TYPICAL)

    private fun best(capacity: Int): NativeRun? = Arena.ofConfined().use { arena ->
        val time = arena.allocate(JAVA_DOUBLE)
        val inputs = arena.allocate(NativeInput.SIZE * capacity, NativePlayer.ALIGNMENT)
        val path = Arena.ofAuto().allocate(NativePlayer.SIZE * capacity, NativePlayer.ALIGNMENT)
        val count = NativeLibrary.check(BEST.invoke(segment, inputs, path, capacity, time) as Int)
        when {
            count == 0 -> null
            count > capacity -> best(count)
            else -> NativeRun(
                List(count) { NativeInput.read(inputs, it * NativeInput.SIZE) },
                List(count) { NativePlayer(path.asSlice(it * NativePlayer.SIZE, NativePlayer.SIZE)) },
                time.get(JAVA_DOUBLE, 0),
            )
        }
    }

    public fun cancel() {
        NativeLibrary.check(CANCEL.invoke(segment) as Int)
    }

    private companion object {
        const val FOUND = 1
        const val ALREADY_THERE = 3
        const val TOO_COMPLEX = 5
        const val TYPICAL = 400

        val NEW = NativeLibrary.function("ma_run_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS)
        val FREE = NativeLibrary.function("ma_run_free", ADDRESS)
        val SEARCH = NativeLibrary.function("ma_run_search", ADDRESS, ADDRESS)
        val CANCEL = NativeLibrary.function("ma_run_cancel", ADDRESS)
        val TICKS = NativeLibrary.function("ma_run_ticks", ADDRESS, ADDRESS)
        val BEST = NativeLibrary.function("ma_run_best", ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS)
    }
}
