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

import net.ccbluex.agent.simulation.isOverMagma
import net.ccbluex.agent.world.Mechanics
import java.util.SplittableRandom

/**
 * Tick-by-tick narrow-tube beam search around a known [guide] run, tightening curves, jump timing, drops and
 * low-ceiling hops within the same movement and turn limits as [Course.start]. Supports starting from a local
 * [window] with widened focus width for fast segment or finish polishing.
 *
 * @agent gemini-4-neon
 */
internal class Beam(
    private val course: Course,
    private val guide: Run,
    private val random: SplittableRandom,
    private val width: Int = DEFAULT_WIDTH,
    tubeWidth: Double = TUBE_WIDTH,
    tubeHeight: Double = TUBE_HEIGHT,
    window: Focus = Focus.FULL,
) {

    /**
     * Local start tick and widened focus span inside a [Beam] sweep.
     */
    data class Focus(val startTick: Int = 0, val focusEnd: Int = 0, val focusWidth: Int = 0) {
        companion object {
            val FULL = Focus()
        }
    }

    private val lane = Lane(guide, tubeWidth, tubeHeight)
    private val guideTicks = guide.ticks
    private val limit = guideTicks.size - 1
    private val extLimit = limit + FOLLOW_SLACK
    private val clampedStart = window.startTick.coerceIn(0, maxOf(limit - 1, 0))
    private val focusEnd = window.focusEnd
    private val focusWidth = if (window.focusWidth > 0) window.focusWidth else width
    private val guideOuterEntry = course.outerEntryTick(guide)
    private val prefersStrafe = course.start.prefersStrafe
    private val scratch = course.start.copy()

    private val maxWidth = maxOf(width, focusWidth)
    private val frontier = Frontier(maxWidth, course.start)
    private val selector = BeamSelect(maxWidth)
    private val children = frontier.children
    private var currCount = if (limit > 0) 1 else 0
    private var anchorParent = 0
    private var anchorChild = -1
    private var tick = clampedStart
    private var bestFinish = -1
    private var bestFinishOuter = Int.MAX_VALUE
    private var bestFinishDistSqr = Double.MAX_VALUE
    private var simulated = 0

    /**
     * Number of player-motion ticks simulated in this beam so far.
     */
    val simulatedTicks: Int
        get() = simulated

    /**
     * The quicker (or earlier-outer-entry) run found, or null if none beat [guide].
     */
    var run: Run? = null
        private set

    init {
        if (currCount > 0) {
            val runner = frontier.curr.runners[0]
            var outer = 0
            for (t in 0 until clampedStart) {
                runner.replay(guideTicks[t])
                if (outer == 0 && course.isInOuterGoal(runner.motion)) outer = t + 1
            }
            frontier.curr.place[0] = clampedStart
            frontier.curr.firstOuter[0] = outer
            val firstGuide = guideTicks.getOrNull(clampedStart)
            frontier.curr.heading[0] = firstGuide?.let { it.yRot - it.strafe * 45f } ?: lane.heading(clampedStart)
            frontier.curr.side[0] = firstGuide?.strafe?.takeIf { it != 0 } ?: if (prefersStrafe) 1 else 0
        }
    }

    /**
     * Advances by one tick; false once a better run is found or no tick remains that could beat [guide].
     */
    fun advance(): Boolean {
        if (run != null || currCount == 0 || tick > extLimit) return false
        children.size = 0
        bestFinish = -1
        bestFinishOuter = Int.MAX_VALUE
        bestFinishDistSqr = Double.MAX_VALUE
        expandTick()
        if (bestFinish >= 0) {
            run = buildRun(bestFinish)
            return false
        }
        if (tick >= extLimit) {
            currCount = 0
            return false
        }
        val activeWidth = if (tick < focusEnd) focusWidth else width
        val nextCount = selector.select(children, anchorChild, activeWidth)
        anchorParent = if (anchorChild >= 0) 0 else -1
        if (nextCount == 0) {
            currCount = 0
            return false
        }
        frontier.advance(selector.selected, nextCount)
        currCount = nextCount
        tick++
        return tick <= extLimit
    }

    private fun expandTick() {
        anchorChild = -1
        val extended = tick >= limit
        for (parent in 0 until currCount) {
            if (extended) {
                val outer = frontier.curr.firstOuter[parent]
                if (outer <= 0 || outer >= guideOuterEntry || tick + 1 - outer > MAX_FOLLOW_TICKS) continue
            }
            expandParent(parent)
        }
    }

    private fun expandParent(parent: Int) {
        val curr = frontier.curr
        val runner = curr.runners[parent]
        val place = curr.place[parent]
        val onGround = runner.motion.onGround
        val ahead = lane.heading(place)
        val isStart = tick == clampedStart
        val count = when {
            isStart -> START_CHILDREN
            onGround -> GROUND_CHILDREN
            else -> AIR_CHILDREN
        }
        val nearGoal = tick >= limit || place >= lane.lastTick - GOAL_WINDOW
        val baseSide = curr.side[parent]
        tryGuide(parent, place)
        val goalEdge = if (nearGoal) course.goalEdgeHeading(runner.motion) else ahead
        val canJump = onGround || runner.motion.isOnClimbable || runner.motion.isInWater
        val overMagma = runner.motion.traits.mechanics != Mechanics.V1_8 && runner.motion.isOverMagma()
        if (!onGround) {
            tryStep(parent = parent, heading = curr.heading[parent], isForward = false, side = 0, jump = false)
        }
        if (nearGoal && curr.firstOuter[parent] == 0) {
            tryGoalDive(
                parent = parent, edge = goalEdge, center = course.goalHeading(runner.motion),
                baseSide = baseSide, canJump = canJump,
            )
        }
        for (i in 0 until count) {
            val heading = sampleHeading(
                index = i, current = curr.heading[parent], ahead = ahead, goal = goalEdge, isStart = isStart,
            )
            val side = sampleSide(i, baseSide, onGround, isStart)
            tryStep(parent = parent, heading = heading, isForward = true, side = side, jump = false)
            if (overMagma) {
                tryStep(parent = parent, heading = heading, isForward = true, side = side, jump = false, sneak = true)
            }
            if (canJump && (!isStart || i % 2 == 0)) {
                tryStep(parent = parent, heading = heading, isForward = true, side = 0, jump = true)
            }
        }
    }

    private fun tryGoalDive(parent: Int, edge: Float, center: Float, baseSide: Int, canJump: Boolean) {
        tryStep(parent = parent, heading = edge, isForward = true, side = baseSide, jump = false)
        if (canJump) tryStep(parent = parent, heading = edge, isForward = true, side = 0, jump = true)
        if (edge != center) {
            tryStep(parent = parent, heading = center, isForward = true, side = baseSide, jump = false)
            if (canJump) tryStep(parent = parent, heading = center, isForward = true, side = 0, jump = true)
        }
    }

    private fun tryGuide(parent: Int, place: Int) {
        val isAnchor = parent == anchorParent && tick < guideTicks.size
        val index = if (isAnchor) tick else place
        if (index >= guideTicks.size) return
        val gt = guideTicks[index]
        val heading = gt.yRot - gt.strafe * 45f
        if (isAnchor) {
            tryAnchorStep(parent, heading, gt)
        } else {
            tryStep(
                parent = parent, heading = heading, isForward = gt.isForward,
                side = gt.strafe, jump = gt.isJumping, sneak = gt.isSneaking,
            )
        }
        if (prefersStrafe && gt.isForward && !gt.isJumping && gt.strafe == 0) {
            tryStep(parent = parent, heading = heading, isForward = true, side = 1, jump = false, sneak = gt.isSneaking)
            tryStep(
                parent = parent, heading = heading, isForward = true, side = -1, jump = false, sneak = gt.isSneaking,
            )
        }
    }

    private fun tryAnchorStep(parent: Int, heading: Float, gt: Tick) {
        val step = simulateStep(
            parent = parent, heading = heading, isForward = gt.isForward,
            side = gt.strafe, jump = gt.isJumping, sneak = gt.isSneaking,
        )
        val motion = scratch.motion
        val outer = nextOuter(parent)
        if (course.isSafe(motion) && course.isAtGoal(motion) && course.canStop(motion)) {
            recordFinish(parent, heading, step, outer)
        }
        if (tick < limit) {
            val nextPlace = minOf(tick + 1, lane.lastTick)
            children.record(
                parent = parent, heading = heading, step = step, place = nextPlace,
                firstOuter = outer, left = lane.left(motion, nextPlace), motion = motion,
            )
            anchorChild = children.size - 1
        }
    }

    private fun sampleHeading(index: Int, current: Float, ahead: Float, goal: Float, isStart: Boolean): Float = when {
        isStart -> sampleStartHeading(index, current, ahead)
        index == 0 -> current
        index == 1 -> ahead
        index == 2 && goal != ahead -> goal
        else -> when (random.nextInt(12)) {
            0 -> current + random.spread(1.8f)
            1, 2 -> current + random.spread(4f)
            3, 4 -> current + random.spread(12f)
            5, 6 -> current + random.spread(28f)
            7 -> ahead + random.spread(14f)
            8 -> ahead + random.spread(45f)
            9, 10 -> current + random.spread(65f)
            else -> ahead + random.spread(120f)
        }
    }

    private fun sampleStartHeading(index: Int, current: Float, ahead: Float): Float {
        val gridSlots = START_OFFSETS.size * 2
        if (index < gridSlots) return ahead + START_OFFSETS[index ushr 1]
        val extra = index - gridSlots
        return when {
            extra < 12 -> current + START_OFFSETS[extra ushr 1]
            extra < 26 -> ahead + random.spread(35f)
            else -> ahead + random.spread(180f)
        }
    }

    private fun sampleSide(index: Int, baseSide: Int, onGround: Boolean, isStart: Boolean): Int {
        if (!prefersStrafe) return if (index % 4 == 3) 1 else 0
        if (isStart) return if ((index and 1) == 0) 1 else -1
        val eff = if (baseSide != 0) baseSide else 1
        return when {
            onGround && index == 4 -> -eff
            !onGround && index >= 5 && random.nextInt(14) == 0 -> -eff
            else -> eff
        }
    }

    private fun simulateStep(
        parent: Int,
        heading: Float,
        isForward: Boolean,
        side: Int,
        jump: Boolean,
        sneak: Boolean = false,
    ): Byte {
        scratch.copyFrom(frontier.curr.runners[parent])
        scratch.step(heading = heading, isForward = isForward, side = side, jump = jump, sneak = sneak)
        simulated++
        return Frontier.packStep(isForward, side, jump, sneak)
    }

    private fun nextOuter(parent: Int): Int {
        val prev = frontier.curr.firstOuter[parent]
        return if (prev > 0) prev else if (course.isInOuterGoal(scratch.motion)) tick + 1 else 0
    }

    private fun tryStep(
        parent: Int,
        heading: Float,
        isForward: Boolean,
        side: Int,
        jump: Boolean,
        sneak: Boolean = false,
    ) {
        val step = simulateStep(parent, heading, isForward, side, jump, sneak)
        val motion = scratch.motion
        if (!course.isSafe(motion)) return
        val outer = nextOuter(parent)
        if (course.isAtGoal(motion) && isFinishCandidate(outer) && course.canStop(motion)) {
            recordFinish(parent, heading, step, outer)
            return
        }
        if (tick >= extLimit) return
        val earlyOuter = outer in 1 until guideOuterEntry && tick + 1 - outer < MAX_FOLLOW_TICKS
        if (tick >= limit && !earlyOuter) return
        val place = lane.place(motion, frontier.curr.place[parent], ticks = 1)
            ?: if (earlyOuter) lane.lastTick else return
        val laneLeft = lane.left(motion, place)
        val baseLeft = if (earlyOuter || place >= lane.lastTick - GOAL_SCORE_WINDOW) {
            minOf(laneLeft, course.goalLeft(motion))
        } else {
            laneLeft
        }
        val left = if (earlyOuter) baseLeft - (guideOuterEntry - outer) * EARLY_OUTER_BONUS else baseLeft
        children.record(parent, heading, step, place, outer, left, motion)
    }

    private fun isFinishCandidate(outer: Int): Boolean {
        val effectiveOuter = if (outer > 0) outer else tick + 1
        val ticks = tick + 1
        val beatsGuide = (effectiveOuter < guideOuterEntry && ticks - effectiveOuter <= MAX_FOLLOW_TICKS) ||
            (effectiveOuter == guideOuterEntry && ticks < guideTicks.size)
        return beatsGuide && effectiveOuter <= bestFinishOuter
    }

    private fun recordFinish(parent: Int, heading: Float, step: Byte, outer: Int) {
        val effectiveOuter = if (outer > 0) outer else tick + 1
        if (!isFinishCandidate(effectiveOuter)) return
        val distSqr = course.goalDistanceSqr(scratch.motion)
        val better = bestFinish < 0 ||
            effectiveOuter < bestFinishOuter ||
            (effectiveOuter == bestFinishOuter && distSqr < bestFinishDistSqr)
        if (!better) return
        children.record(parent, heading, step, lane.lastTick, effectiveOuter, 0f, scratch.motion)
        bestFinish = children.size - 1
        bestFinishOuter = effectiveOuter
        bestFinishDistSqr = distSqr
    }

    private fun buildRun(finishIdx: Int): Run {
        val layers = frontier.layers
        val tailCount = layers.size + 1
        val headings = FloatArray(tailCount)
        val steps = ByteArray(tailCount)
        headings[tailCount - 1] = children.heading[finishIdx]
        steps[tailCount - 1] = children.step[finishIdx]
        var node = children.parent[finishIdx]
        for (t in layers.lastIndex downTo 0) {
            val layer = layers[t]
            headings[t] = layer.heading[node]
            steps[t] = layer.step[node]
            node = layer.parent[node]
        }
        scratch.copyFrom(course.start)
        val list = ArrayList<Tick>(clampedStart + tailCount)
        for (t in 0 until clampedStart) {
            scratch.replay(guideTicks[t])
            list.add(guideTicks[t])
        }
        for (t in 0 until tailCount) {
            val step = steps[t]
            val isForward = Frontier.unpackForward(step)
            val sneak = Frontier.unpackSneak(step)
            scratch.step(headings[t], isForward, Frontier.unpackSide(step), Frontier.unpackJump(step), sneak)
            list.add(Tick(scratch.yRot, isForward, scratch.strafe, scratch.isJumping, scratch.motion.position, sneak))
        }
        return Run.fromTicks(course.start.motion.position, list)
    }

    private companion object {
        const val DEFAULT_WIDTH = 500
        const val START_CHILDREN = 96
        const val AIR_CHILDREN = 7
        const val GROUND_CHILDREN = 15
        const val TUBE_WIDTH = 3.2
        const val TUBE_HEIGHT = 2.4
        const val GOAL_WINDOW = 24
        const val GOAL_SCORE_WINDOW = 16
        const val FOLLOW_SLACK = 7
        const val MAX_FOLLOW_TICKS = 10
        const val EARLY_OUTER_BONUS = 5f
        val START_OFFSETS = floatArrayOf(
            0f, 1f, -1f, 2.5f, -2.5f, 5f, -5f, 8f, -8f, 12f, -12f, 18f, -18f, 26f, -26f,
            36f, -36f, 48f, -48f, 65f, -65f, 85f, -85f, 110f, -110f, 145f, -145f, 180f,
        )
    }
}
