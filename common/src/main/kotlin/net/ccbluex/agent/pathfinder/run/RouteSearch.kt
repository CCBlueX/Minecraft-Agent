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
 * Searches the quickest run over [course], every hop simulated as the game moves the player: [Pass]es led by the
 * [Field] until one finds a run or too many find none, then more around the best run so far, until some in a row find
 * none quicker or [System.nanoTime] is at [deadline]. The hops are random, so searches with another [seed] find other
 * runs.
 *
 * @agent claude-opus-5-6
 */
internal class RouteSearch(private val course: Course, seed: Long, private val deadline: Long) : Search<Run> {

    private val random = SplittableRandom(seed)
    private var pass: Pass? = null
    private var stuckPasses = 0
    private var idlePasses = 0
    private var best: Run? = null

    override fun advance(): Outcome<Run> {
        val resumed = System.nanoTime()
        do {
            val outcome = step()
            if (outcome != Outcome.Searching) {
                return outcome
            }
        } while (System.nanoTime() - resumed < SLICE_NANOS)
        return when {
            System.nanoTime() < deadline -> Outcome.Searching
            else -> best?.let { Outcome.Found(it) } ?: Outcome.Failed(Failure.TIMED_OUT)
        }
    }

    private fun step(): Outcome<Run> {
        if (!course.field.isDone) {
            course.field.advance()
            return Outcome.Searching
        }
        if (course.field.ticks == Float.MAX_VALUE) {
            return Outcome.Failed(Failure.NO_PATH)
        }
        val pass = pass ?: Pass(course, best, random.split()).also { pass = it }
        if (pass.advance()) {
            return Outcome.Searching
        }

        this.pass = null
        val run = pass.run
        if (run == null) {
            course.field.avoid(pass.stuck)
            return if (++stuckPasses < MAX_STUCK_PASSES) Outcome.Searching else Outcome.Failed(Failure.NO_PATH)
        }
        idlePasses = if (run.ticks.size < (best?.ticks?.size ?: Int.MAX_VALUE)) 0 else idlePasses + 1
        best = run
        return if (idlePasses < MAX_IDLE_PASSES) Outcome.Searching else Outcome.Found(run)
    }

    private companion object {
        const val MAX_STUCK_PASSES = 20
        const val MAX_IDLE_PASSES = 5
        val SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(90)
    }
}
