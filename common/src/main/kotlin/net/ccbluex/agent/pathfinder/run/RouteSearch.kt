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
 * full and windowed [Beam] polishing around it until all polishing stages find none quicker or [System.nanoTime] is at
 * [deadline]. When a bounded search finishes a cycle with budget to spare, it restarts from a fresh unguided [Pass] to
 * explore an alternate jump topology.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class RouteSearch(private val course: Course, seed: Long, private val deadline: Long) : Search<Run> {

    private val seedSlot = Math.floorMod(seed, PACES.size)
    private val random = SplittableRandom(seed)
    private var field: Field? = null
    private var waterFallback = false
    private val started = System.nanoTime()
    private val hasDeadline = deadline != Long.MAX_VALUE
    private val beamDeadline = if (hasDeadline) {
        maxOf(started + 1L, deadline - POLISH_RESERVE_NANOS)
    } else {
        Long.MAX_VALUE
    }
    private var beamSoftStart = if (hasDeadline) {
        started + ((beamDeadline - started) * PASS_SOFT_FRACTION).toLong()
    } else {
        Long.MAX_VALUE
    }
    private var beamHardStart = if (hasDeadline) {
        started + ((beamDeadline - started) * PASS_HARD_FRACTION).toLong()
    } else {
        Long.MAX_VALUE
    }
    private var pass: Pass? = null
    private var beam: Beam? = null
    private var polish: Polish? = null
    private var stuckPasses = 0
    private var idlePasses = 0
    private var unguidedTries = 0
    private var restarts = 0
    private var passSimulated = 0L
    private var totalSimulated = 0L
    private var phase = Phase.PASS
    internal val isPolishing: Boolean
        get() = phase != Phase.PASS
    private var passBest: Run? = null
    private var best: Run? = null
    private var bestOuter = Int.MAX_VALUE
    private var segments: List<Windows.Segment> = emptyList()

    private enum class Phase { PASS, BEAM, POLISH }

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

    private fun activeField(): Field = field ?: course.fieldWith(
        pace = PACES[seedSlot],
        waterScale = WATER_SCALES[seedSlot],
        allowWater = ALLOW_WATER[seedSlot],
    ).also { field = it }

    private fun step(): Outcome<Run> {
        val f = activeField()
        if (!f.isDone) {
            f.advance()
            return Outcome.Searching
        }
        if (f.ticks == Float.MAX_VALUE) {
            if (!ALLOW_WATER[seedSlot] && !waterFallback) {
                waterFallback = true
                field = course.rebuildField(PACES[seedSlot], WATER_SCALES[seedSlot], allowWater = true)
                return Outcome.Searching
            }
            return Outcome.Failed(Failure.NO_PATH)
        }
        return when (phase) {
            Phase.PASS -> stepPass()
            Phase.BEAM -> stepBeam()
            Phase.POLISH -> stepPolish()
        }
    }

    private fun shouldStartBeam(midPass: Boolean): Boolean {
        if (best == null) return false
        val allowSoft = !midPass && idlePasses >= if (restarts > 0) 1 else 2
        return if (hasDeadline) {
            val now = System.nanoTime()
            now >= beamHardStart || (allowSoft && now >= beamSoftStart)
        } else {
            val currentSim = passSimulated + (pass?.simulatedTicks ?: 0)
            currentSim >= passHardSimulated() || (allowSoft && currentSim >= passSoftSimulated())
        }
    }

    private fun passSoftSimulated(): Long = if (restarts > 0) RESTART_PASS_SIMULATED else SOFT_PASS_SIMULATED

    private fun passHardSimulated(): Long = if (restarts > 0) RESTART_PASS_HARD_SIMULATED else HARD_PASS_SIMULATED

    private fun stepPass(): Outcome<Run> {
        if (shouldStartBeam(midPass = pass != null)) {
            val sim = pass?.simulatedTicks ?: 0
            passSimulated += sim
            totalSimulated += sim
            this.pass = null
            enterBeam()
            return Outcome.Searching
        }
        val current = pass ?: newPass().also { pass = it }
        if (current.advance()) return Outcome.Searching
        passSimulated += current.simulatedTicks
        totalSimulated += current.simulatedTicks
        this.pass = null
        val run = current.run
        if (run == null) {
            activeField().avoid(current.stuck)
            return if (++stuckPasses < MAX_STUCK_PASSES) Outcome.Searching else Outcome.Failed(Failure.NO_PATH)
        }
        val prevPassBest = passBest
        val improvedPass = prevPassBest == null || run.ticks.size < prevPassBest.ticks.size
        idlePasses = if (improvedPass) 0 else idlePasses + 1
        if (improvedPass || run.ticks.size == prevPassBest.ticks.size) {
            passBest = run
        }
        recordBest(run)
        val maxIdle = if (restarts > 0) RESTART_IDLE_HOPS else MAX_IDLE_HOPS
        if (idlePasses >= maxIdle) enterBeam()
        return Outcome.Searching
    }

    private fun enterBeam() {
        phase = Phase.BEAM
        idlePasses = 0
        segments = best?.let(Windows::slowest) ?: emptyList()
    }

    private fun enterPolish(): Outcome<Run> {
        val guide = best ?: return Outcome.Failed(Failure.NO_PATH)
        beam = null
        phase = Phase.POLISH
        polish = Polish(course, guide, random.split(), deadline)
        return Outcome.Searching
    }

    private fun stepPolish(): Outcome<Run> {
        val current = polish ?: return best?.let { Outcome.Found(it) } ?: Outcome.Failed(Failure.NO_PATH)
        val more = current.advance()
        recordBest(current.best)
        if (more) return Outcome.Searching
        totalSimulated += current.simulatedTicks
        polish = null
        return Outcome.Found(best ?: current.best)
    }

    private fun recordBest(candidate: Run): Boolean {
        val current = best
        val candidateOuter = course.outerEntryTick(candidate)
        val better = current == null ||
            candidateOuter < bestOuter ||
            (candidateOuter == bestOuter && candidate.ticks.size < current.ticks.size)
        if (better) {
            best = candidate
            bestOuter = candidateOuter
        }
        return better
    }

    private fun newPass(): Pass {
        val guide = passBest
        val retryUnguided = guide != null &&
            restarts == 0 &&
            unguidedTries == 1 &&
            guide.ticks.size > activeField().ticks * OUTLIER_RATIO + OUTLIER_SLACK
        if (guide == null || retryUnguided) {
            unguidedTries++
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

    private var beamGuide: Run? = null

    private fun stepBeam(): Outcome<Run> {
        val guide = best ?: return Outcome.Failed(Failure.NO_PATH)
        if (hasDeadline && System.nanoTime() >= beamDeadline) {
            totalSimulated += beam?.simulatedTicks ?: 0
            return enterPolish()
        }
        val current = beam ?: nextBeam(guide, idlePasses).also { beam = it }
        if (current.advance()) return Outcome.Searching
        totalSimulated += current.simulatedTicks
        this.beam = null
        val target = beamGuide ?: guide
        beamGuide = null
        val improved = current.run
        if (improved != null && recordBest(improved)) {
            idlePasses = 0
            segments = Windows.slowest(improved)
        } else if (improved != null && target !== guide && improved.ticks.size < target.ticks.size) {
            passBest = improved
            idlePasses = 0
        } else {
            idlePasses++
        }
        val maxStages = when {
            guide.ticks.size < MIN_RESTART_TICKS -> SHORT_BEAM_STAGES
            restarts > 0 -> RESTART_BEAM_STAGES
            else -> FULL_BEAM_STAGES
        }
        if (idlePasses < maxStages) return Outcome.Searching
        if (tryRestart(guide)) return Outcome.Searching
        return enterPolish()
    }

    private fun tryRestart(guide: Run): Boolean {
        if (guide.ticks.size < MIN_RESTART_TICKS || restarts >= MAX_RESTARTS) return false
        if (hasDeadline) {
            val now = System.nanoTime()
            val remaining = beamDeadline - now
            if (remaining < RESTART_MARGIN_NANOS) return false
            beamSoftStart = now + (remaining * RESTART_PASS_SOFT).toLong()
            beamHardStart = now + (remaining * RESTART_PASS_HARD).toLong()
        } else {
            if (totalSimulated >= UNBOUNDED_RESTART_SIMULATED) return false
        }
        restarts++
        phase = Phase.PASS
        passBest = null
        idlePasses = 0
        passSimulated = 0L
        return true
    }

    private fun nextBeam(guide: Run, stage: Int): Beam {
        val altGuide = passBest?.takeIf {
            restarts > 0 && stage == 0 && it !== guide && it.ticks.size <= guide.ticks.size + ALT_GUIDE_SLACK
        }
        if (altGuide != null) {
            beamGuide = altGuide
            return fullBeam(altGuide, width = 560, tubeWidth = 3.8, tubeHeight = 2.8)
        }
        beamGuide = guide
        return when (stage) {
            0 -> fullBeam(guide, width = 480, tubeWidth = 3.2, tubeHeight = 2.4)
            1 -> suffixBeam(guide = guide, width = 1600, tubeWidth = 4.2, tubeHeight = 2.8, suffix = SUFFIX_SHORT)
            2 -> fullBeam(guide, width = 840, tubeWidth = 4.0, tubeHeight = 2.8)
            3 -> segmentBeam(
                guide = guide, segIndex = 0, width = 480, focusWidth = 1500, tubeWidth = 4.2, tubeHeight = 2.8,
            )
            4 -> suffixBeam(guide = guide, width = 2000, tubeWidth = 5.0, tubeHeight = 3.4, suffix = SUFFIX_LONG)
            else -> fullBeam(guide, width = 1120, tubeWidth = 5.0, tubeHeight = 3.4)
        }
    }

    private fun fullBeam(guide: Run, width: Int, tubeWidth: Double, tubeHeight: Double): Beam = Beam(
        course = course, guide = guide, random = random.split(),
        width = width, tubeWidth = tubeWidth, tubeHeight = tubeHeight,
    )

    private fun suffixBeam(guide: Run, width: Int, tubeWidth: Double, tubeHeight: Double, suffix: Int): Beam = Beam(
        course = course,
        guide = guide,
        random = random.split(),
        width = width,
        tubeWidth = tubeWidth,
        tubeHeight = tubeHeight,
        window = Beam.Focus(startTick = maxOf(0, guide.ticks.size - suffix)),
    )

    private fun segmentBeam(
        guide: Run,
        segIndex: Int,
        width: Int,
        focusWidth: Int,
        tubeWidth: Double,
        tubeHeight: Double,
    ): Beam {
        val seg = segments.getOrNull(segIndex)
            ?: return Beam(
                course = course,
                guide = guide,
                random = random.split(),
                width = maxOf(width, 640),
                tubeWidth = tubeWidth,
                tubeHeight = tubeHeight,
            )
        return Beam(
            course = course,
            guide = guide,
            random = random.split(),
            width = width,
            tubeWidth = tubeWidth,
            tubeHeight = tubeHeight,
            window = Beam.Focus(startTick = seg.startTick, focusEnd = seg.focusEnd, focusWidth = focusWidth),
        )
    }

    private companion object {
        const val MAX_STUCK_PASSES = 20
        const val WIDE_LANE_WIDTH = 4.5
        const val WIDE_LANE_HEIGHT = 3.0
        const val EXTRA_WIDE_LANE_WIDTH = 6.0
        const val EXTRA_WIDE_LANE_HEIGHT = 4.0
        const val MAX_IDLE_HOPS = 4
        const val RESTART_IDLE_HOPS = 2
        const val FULL_BEAM_STAGES = 6
        const val RESTART_BEAM_STAGES = 3
        const val SHORT_BEAM_STAGES = 3
        const val MAX_RESTARTS = 2
        const val MIN_RESTART_TICKS = 80
        const val ALT_GUIDE_SLACK = 4
        const val OUTLIER_RATIO = 1.35f
        const val OUTLIER_SLACK = 25f
        const val SUFFIX_SHORT = 56
        const val SUFFIX_LONG = 96
        const val PASS_SOFT_FRACTION = 0.70
        const val PASS_HARD_FRACTION = 0.84
        const val RESTART_PASS_SOFT = 0.40
        const val RESTART_PASS_HARD = 0.52
        const val SOFT_PASS_SIMULATED = 40_000_000L
        const val HARD_PASS_SIMULATED = 54_000_000L
        const val RESTART_PASS_SIMULATED = 10_000_000L
        const val RESTART_PASS_HARD_SIMULATED = 14_000_000L
        const val UNBOUNDED_RESTART_SIMULATED = 40_000_000L
        val RESTART_MARGIN_NANOS = TimeUnit.MILLISECONDS.toNanos(3500)
        val POLISH_RESERVE_NANOS = TimeUnit.MILLISECONDS.toNanos(950)
        val PACES = doubleArrayOf(Field.PACE, 2.55, 2.25)
        val WATER_SCALES = doubleArrayOf(1.0, 1.0, 8.0)
        val ALLOW_WATER = booleanArrayOf(true, true, true)
        val SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(90)
    }
}
