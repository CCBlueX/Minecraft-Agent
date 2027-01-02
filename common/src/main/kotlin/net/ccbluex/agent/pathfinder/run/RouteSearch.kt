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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import java.util.SplittableRandom
import java.util.concurrent.TimeUnit

/**
 * Searches the quickest run over [course], every hop simulated as the game moves the player: [Sweep]es led by the
 * [Field] until one finds a run or too many find none, then more around that run until some in a row find none quicker.
 * It begins again from nothing until that finds no quicker run many times in a row, or [budget] ticks were simulated.
 * The same [seed] finds the same run on any machine and with any number of [threads], unless [timeoutNanos] elapses
 * first.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class RouteSearch(
    private val course: Course,
    threads: Int,
    private val budget: Long,
    seed: Long,
    private val started: Long = System.nanoTime(),
    private val timeoutNanos: Long = Long.MAX_VALUE,
    private val nanoTime: () -> Long = System::nanoTime,
) : Search<Run> {

    private val copies = CourseCopies(course, threads)
    private val random = SplittableRandom(seed)
    private var sweep: Sweep? = null
    private var stuckPasses = 0
    private var idlePasses = 0
    private var idleTries = 0

    /**
     * The quickest run since the search began again.
     */
    private var run: Run? = null
    private var earlier = 0L

    @Volatile
    private var simulated = 0L

    /**
     * The quickest run so far.
     */
    @Volatile
    var best: Run? = null
        private set

    /**
     * How much of [budget] is used up.
     */
    val progress: Float
        get() = (simulated.toFloat() / budget).coerceAtMost(1f)

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    override fun advance(): Outcome<Run> {
        val resumed = nanoTime()
        do {
            val outcome = step()
            if (outcome != Outcome.Searching) {
                return outcome
            }
        } while (nanoTime() - resumed < SLICE_NANOS)
        return Outcome.Searching
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun step(): Outcome<Run> {
        when {
            simulated >= budget || nanoTime() - started >= timeoutNanos -> return end(Failure.TIMED_OUT)
            !course.field.isDone -> course.field.advance()
            course.field.ticks == Float.MAX_VALUE || stuckPasses >= MAX_STUCK_PASSES -> return end(Failure.NO_PATH)
            idleTries == MAX_IDLE_TRIES -> return end(Failure.NO_PATH)
            else -> search()
        }
        return Outcome.Searching
    }

    private fun end(failure: Failure): Outcome<Run> = best?.let { Outcome.Found(it) } ?: Outcome.Failed(failure)

    private fun search() {
        val sweep = sweep ?: Sweep(copies, run, random.split()).also { sweep = it }
        val goesOn = sweep.advance()
        simulated = earlier + sweep.simulated
        if (goesOn) {
            return
        }

        this.sweep = null
        earlier = simulated
        val found = sweep.run
        if (found == null) {
            stuckPasses++
            course.field.avoid(sweep.stuck)
            return
        }
        idlePasses = if (found.isQuicker(run)) 0 else idlePasses + 1
        run = found
        if (idlePasses == MAX_IDLE_PASSES) {
            beginAgain()
        } else if (found.isQuicker(best)) {
            best = found
            idleTries = -1
        }
    }

    private fun beginAgain() {
        idleTries++
        idlePasses = 0
        run = null
    }

    private fun Run.isQuicker(other: Run?): Boolean = other == null || ticks.size < other.ticks.size

    private companion object {
        const val MAX_STUCK_PASSES = 20
        const val MAX_IDLE_PASSES = 2
        const val MAX_IDLE_TRIES = 20
        val SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(90)
    }
}
