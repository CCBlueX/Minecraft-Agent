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

    private val seedSlot = Math.floorMod(seed, PACES.size)
    private val random = SplittableRandom(seed)
    private val field by lazy { course.fieldWith(PACES[seedSlot]) }
    private val started = System.nanoTime()
    private val hasDeadline = deadline != Long.MAX_VALUE
    private val beamSoftStart = if (hasDeadline) {
        started + ((deadline - started) * PASS_SOFT_FRACTION).toLong()
    } else {
        Long.MAX_VALUE
    }
    private val beamHardStart = if (hasDeadline) {
        started + ((deadline - started) * PASS_HARD_FRACTION).toLong()
    } else {
        Long.MAX_VALUE
    }
    private var pass: Pass? = null
    private var beam: Beam? = null
    private var stuckPasses = 0
    private var idlePasses = 0
    private var passSimulated = 0L
    private var polishing = false
    private var passBest: Run? = null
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

    private fun shouldStartBeam(midPass: Boolean): Boolean {
        if (best == null) return false
        val currentSim = passSimulated + (pass?.simulatedTicks ?: 0)
        return if (hasDeadline) {
            val now = System.nanoTime()
            now >= beamHardStart || (!midPass && idlePasses >= 1 && now >= beamSoftStart)
        } else {
            currentSim >= HARD_PASS_SIMULATED || (!midPass && idlePasses >= 1 && currentSim >= SOFT_PASS_SIMULATED)
        }
    }

    private fun stepPass(): Outcome<Run> {
        if (shouldStartBeam(midPass = pass != null)) {
            passSimulated += pass?.simulatedTicks ?: 0
            this.pass = null
            polishing = true
            idlePasses = 0
            return Outcome.Searching
        }
        val current = pass ?: newPass().also { pass = it }
        if (current.advance()) return Outcome.Searching
        passSimulated += current.simulatedTicks
        this.pass = null
        val run = current.run
        if (run == null) {
            field.avoid(current.stuck)
            return if (++stuckPasses < MAX_STUCK_PASSES) Outcome.Searching else Outcome.Failed(Failure.NO_PATH)
        }
        val prevPassBest = passBest
        val improvedPass = prevPassBest == null || run.ticks.size < prevPassBest.ticks.size
        idlePasses = if (improvedPass) 0 else idlePasses + 1
        if (improvedPass || run.ticks.size == prevPassBest.ticks.size) {
            passBest = run
        }
        val prevBest = best
        if (prevBest == null || run.ticks.size < prevBest.ticks.size) {
            best = run
        }
        if (idlePasses >= MAX_IDLE_HOPS) {
            polishing = true
            idlePasses = 0
        }
        return Outcome.Searching
    }

    private fun newPass(): Pass {
        val guide = passBest ?: best
        if (guide == null) {
            return Pass(course, best = null, random = random.split())
        }
        if (idlePasses % 2 != 1) {
            return Pass(course, guide, random.split())
        }
        return if (idlePasses >= 3) {
            Pass(course, guide, random.split(), EXTRA_WIDE_LANE_WIDTH, EXTRA_WIDE_LANE_HEIGHT)
        } else {
            Pass(course, guide, random.split(), WIDE_LANE_WIDTH, WIDE_LANE_HEIGHT)
        }
    }

    private fun stepBeam(): Outcome<Run> {
        val guide = best ?: return Outcome.Failed(Failure.NO_PATH)
        val stage = minOf(idlePasses, BEAM_WIDTHS.lastIndex)
        val current = beam ?: Beam(
            course = course,
            guide = guide,
            random = random.split(),
            width = BEAM_WIDTHS[stage],
            tubeWidth = BEAM_TUBE_WIDTHS[stage],
            tubeHeight = BEAM_TUBE_HEIGHTS[stage],
        ).also { beam = it }
        if (current.advance()) return Outcome.Searching
        this.beam = null
        val improved = current.run
        if (improved != null && improved.ticks.size < guide.ticks.size) {
            best = improved
            idlePasses = 0
        } else {
            idlePasses++
        }
        if (idlePasses < MAX_IDLE_BEAMS) return Outcome.Searching
        return Outcome.Found(best ?: guide)
    }

    private companion object {
        const val MAX_STUCK_PASSES = 20
        const val WIDE_LANE_WIDTH = 4.5
        const val WIDE_LANE_HEIGHT = 3.0
        const val EXTRA_WIDE_LANE_WIDTH = 6.0
        const val EXTRA_WIDE_LANE_HEIGHT = 4.0
        const val MAX_IDLE_HOPS = 4
        const val MAX_IDLE_BEAMS = 3
        const val PASS_SOFT_FRACTION = 0.72
        const val PASS_HARD_FRACTION = 0.84
        const val SOFT_PASS_SIMULATED = 42_000_000L
        const val HARD_PASS_SIMULATED = 54_000_000L
        val PACES = doubleArrayOf(Field.PACE, 2.55, 2.25)
        val BEAM_WIDTHS = intArrayOf(480, 800, 1040)
        val BEAM_TUBE_WIDTHS = doubleArrayOf(3.2, 4.0, 5.0)
        val BEAM_TUBE_HEIGHTS = doubleArrayOf(2.4, 2.8, 3.4)
        val SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(90)
    }
}
