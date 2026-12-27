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
 * [Field] until one finds a run or too many find none, then hop-level refinement around the best run, then tick-level
 * [Beam] polishing around it until several passes in a row find none quicker or [System.nanoTime] is at [deadline].
 * The hops and steps are random, so searches with another [seed] find other runs.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class RouteSearch(private val course: Course, seed: Long, private val deadline: Long) : Search<Run> {

    private val random = SplittableRandom(seed)
    private val field by lazy { course.fieldWith(PACES[Math.floorMod(seed, PACES.size)]) }
    private var pass: Pass? = null
    private var beam: Beam? = null
    private var stuckPasses = 0
    private var idlePasses = 0
    private var polishing = false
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
        if (!field.isDone) {
            field.advance()
            return Outcome.Searching
        }
        if (field.ticks == Float.MAX_VALUE) {
            return Outcome.Failed(Failure.NO_PATH)
        }
        return if (polishing) stepBeam() else stepPass()
    }

    private fun stepPass(): Outcome<Run> {
        val current = pass ?: newPass().also { pass = it }
        if (current.advance()) return Outcome.Searching
        this.pass = null
        val run = current.run
        if (run == null) {
            field.avoid(current.stuck)
            return if (++stuckPasses < MAX_STUCK_PASSES) Outcome.Searching else Outcome.Failed(Failure.NO_PATH)
        }
        idlePasses = if (run.ticks.size < (best?.ticks?.size ?: Int.MAX_VALUE)) 0 else idlePasses + 1
        best = run
        if (idlePasses >= MAX_IDLE_HOPS) {
            polishing = true
            idlePasses = 0
        }
        return Outcome.Searching
    }

    private fun newPass(): Pass {
        val current = best
        if (current == null || idlePasses % 2 != 1) {
            return Pass(course, current, random.split())
        }
        return Pass(course, current, random.split(), WIDE_LANE_WIDTH, WIDE_LANE_HEIGHT)
    }

    private fun stepBeam(): Outcome<Run> {
        val guide = best ?: return Outcome.Failed(Failure.NO_PATH)
        val width = BEAM_WIDTHS[minOf(idlePasses, BEAM_WIDTHS.lastIndex)]
        val current = beam ?: Beam(course, guide, random.split(), width).also { beam = it }
        if (current.advance()) return Outcome.Searching
        this.beam = null
        val improved = current.run
        if (improved != null && improved.ticks.size < guide.ticks.size) {
            best = improved
            idlePasses = 0
        } else {
            idlePasses++
        }
        return if (idlePasses < MAX_IDLE_BEAMS) Outcome.Searching else Outcome.Found(best ?: guide)
    }

    private companion object {
        const val MAX_STUCK_PASSES = 20
        const val WIDE_LANE_WIDTH = 4.5
        const val WIDE_LANE_HEIGHT = 3.0
        const val MAX_IDLE_HOPS = 5
        const val MAX_IDLE_BEAMS = 2
        val PACES = doubleArrayOf(Field.PACE, 2.55, 2.25)
        val BEAM_WIDTHS = intArrayOf(520, 880)
        val SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(90)
    }
}
