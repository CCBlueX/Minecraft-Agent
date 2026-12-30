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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.run.Schedule.Edit
import net.ccbluex.agent.pathfinder.run.Schedule.FLAG_FORCE_JUMP
import net.ccbluex.agent.pathfinder.run.Schedule.FLAG_GOAL_DIVE
import net.ccbluex.agent.pathfinder.run.Schedule.FLAG_NO_JUMP
import net.ccbluex.agent.pathfinder.run.Schedule.FLAG_REAIM
import net.ccbluex.agent.pathfinder.run.Schedule.KEEP_SIDE
import net.ccbluex.agent.pathfinder.run.Schedule.Plan
import net.ccbluex.agent.pathfinder.run.Schedule.Segment
import net.ccbluex.agent.pathfinder.run.Schedule.Trail
import java.util.SplittableRandom
import java.util.concurrent.TimeUnit
import kotlin.math.atan2

/**
 * Post-beam event-synchronized hop-schedule and continuous-heading polisher for a [Run]. Tests finish-zone dives,
 * ground-tick deletions, takeoff shifts, air-coast braking, ledge drops, strafe flips and fine yaw tightening while
 * keeping downstream hops synchronized to actual landings, verified tick-by-tick through [Runner.step] and
 * [Course.isSafe].
 *
 * @agent gemini-4-neon
 */
internal class Polish(
    private val course: Course,
    initial: Run,
    private val random: SplittableRandom,
    private val deadline: Long,
) {

    var best: Run = initial
        private set

    var simulatedTicks = 0
        private set

    private var subTickAccepts = 0
    private val hasDeadline = deadline != Long.MAX_VALUE
    private val prefersStrafe = course.start.prefersStrafe
    private val scratch = course.start.copy()
    private var plan = Plan(course, initial)
    private val trail = Trail().also { it.ensure(plan.size + FOLLOW_SLACK + 30) }
    private val curveFit = CurveFit(course)

    private var stage = 0
    private var cursor = maxOf(0, plan.segs.size - FINISH_SEGS)
    private var curveDropTried = 0
    private var curveDeadline = Long.MAX_VALUE
    private var randomTrials = 0

    private var trialFrom = 0
    private var trialK = 0
    private var trialMaxTicks = 0
    private var trialOuter = 0
    private var trialPreOuter = Double.MAX_VALUE
    private var trialModIdx = 0
    private var trialMod = Edit()

    /**
     * Advances polishing for up to one time slice; returns false once all stages finish or [deadline] is reached.
     */
    fun advance(): Boolean {
        val sliceEnd = System.nanoTime() + SLICE_NANOS
        while (System.nanoTime() < sliceEnd) {
            if (hasDeadline && System.nanoTime() >= deadline) return false
            if (!stepOne()) return false
        }
        return !hasDeadline || System.nanoTime() < deadline
    }

    private fun load(run: Run, resetStage: Boolean) {
        best = run
        plan = Plan(course, run)
        trail.ensure(plan.size + FOLLOW_SLACK + 30)
        if (!resetStage) return
        stage = 0
        cursor = maxOf(0, plan.segs.size - FINISH_SEGS)
        curveDropTried = 0
        randomTrials = 0
        subTickAccepts = 0
    }

    private fun stepOne(): Boolean = when (stage) {
        0 -> stepFinish()
        1 -> stepSchedule()
        2 -> stepYaw(COARSE_YAWS, nextStage = 3, airOnly = false)
        3 -> stepYaw(FINE_YAWS, nextStage = 4, airOnly = true)
        4 -> stepCurve()
        else -> stepRandom()
    }

    private fun stepFinish(): Boolean {
        if (cursor >= plan.segs.size) return enterStage(1)
        val si = cursor++
        val seg = plan.segs[si]
        if (!seg.isPlain) return true
        val dive = FLAG_GOAL_DIVE or FLAG_REAIM
        val altFlag = if (seg.jumps) FLAG_NO_JUMP else FLAG_FORCE_JUMP
        for (dy in FINISH_YAWS) {
            val hit = tryMod(si, Edit(yawDelta = dy, flags = dive)) ||
                (seg.groundRun > 0 && tryMod(si, Edit(groundDelta = -1, yawDelta = dy, flags = dive))) ||
                tryMod(si, Edit(yawDelta = dy, flags = dive or altFlag))
            if (hit) break
        }
        return true
    }

    private fun stepCurve(): Boolean {
        val expired = curveDeadline != Long.MAX_VALUE && System.nanoTime() >= curveDeadline
        if (cursor < 0 || curveDropTried >= MAX_CURVE_EDITS || expired) return enterStage(5)
        val simBefore = curveFit.simulatedTicks
        val idx = cursor--
        if (idx < plan.segs.size && plan.segs[idx].isPlain) curveDropTried++
        val improved = curveFit.trySegment(plan, idx, curveDeadline)
        simulatedTicks += curveFit.simulatedTicks - simBefore
        if (improved != null) load(improved, resetStage = true)
        return true
    }

    private fun stepSchedule(): Boolean {
        if (cursor < 0) return enterStage(2)
        val si = cursor--
        val seg = plan.segs[si]
        if (!seg.isPlain) return true
        if (!tryGroundSchedule(si, seg) && !(seg.jumps && tryJumpSchedule(si, seg)) && prefersStrafe) {
            tryMod(si, Edit(sideOverride = if (seg.side >= 0) -1 else 1))
        }
        return true
    }

    private fun tryGroundSchedule(si: Int, seg: Segment): Boolean =
        seg.groundRun > 0 && SCHED_YAWS.any { dy -> tryMod(si, Edit(groundDelta = -1, yawDelta = dy)) }

    private fun tryJumpSchedule(si: Int, seg: Segment): Boolean =
        SCHED_YAWS.any { dy ->
            tryMod(si, Edit(yawDelta = dy, flags = FLAG_REAIM or FLAG_NO_JUMP)) ||
                tryMod(si, Edit(groundDelta = 1, nextGroundDelta = -1, yawDelta = dy))
        } || tryCoastSchedule(si, seg)

    private fun tryCoastSchedule(si: Int, seg: Segment): Boolean {
        val airLen = seg.endTick - seg.startTick - seg.groundRun - 1
        return airLen >= 5 && (2..4).any { off ->
            val c = airLen - off
            c >= 1 && (tryMod(si, Edit(coast = Schedule.packCoast(c, 1))) ||
                tryMod(si, Edit(coast = Schedule.packCoast(c, 2))))
        }
    }

    private fun stepYaw(yaws: FloatArray, nextStage: Int, airOnly: Boolean): Boolean {
        if (cursor < 0) return enterStage(nextStage)
        val si = cursor--
        if (plan.segs[si].isPlain) {
            yaws.any { dy -> tryMod(si, Edit(yawDelta = dy)) || (airOnly && tryMod(si, Edit(airYawDelta = dy))) }
        }
        return true
    }

    private fun enterStage(nextStage: Int): Boolean {
        stage = nextStage
        cursor = when (nextStage) {
            4 -> plan.segs.size
            5 -> 0
            else -> plan.segs.lastIndex
        }
        if (nextStage == 4) {
            curveDropTried = 0
            val budget = if (hasDeadline) CURVE_BUDGET_NANOS else UNBOUNDED_CURVE_BUDGET_NANOS
            curveDeadline = minOf(deadline, System.nanoTime() + budget)
        }
        return true
    }

    private fun stepRandom(): Boolean {
        val limit = if (hasDeadline) Int.MAX_VALUE else UNBOUNDED_RANDOM_TRIALS
        if (randomTrials >= limit || plan.segs.isEmpty()) return false
        repeat(64) {
            if ((hasDeadline && System.nanoTime() >= deadline) || randomTrials++ >= limit) return false
            val si = pickRandomSegment()
            val seg = plan.segs[si]
            if (!seg.isPlain) return@repeat
            val isFin = si >= plan.segs.size - FINISH_SEGS
            val edit = Schedule.randomEdit(random, seg, isFin, prefersStrafe)
            if (tryMod(si, edit)) return true
        }
        return true
    }

    private fun pickRandomSegment(): Int = if (random.nextInt(3) == 0) {
        maxOf(0, plan.segs.size - FINISH_SEGS) + random.nextInt(minOf(plan.segs.size, FINISH_SEGS))
    } else {
        random.nextInt(plan.segs.size)
    }

    private fun tryMod(modIdx: Int, edit: Edit): Boolean {
        val p = plan
        trialFrom = p.segs[modIdx].startTick
        trialK = trialFrom
        trialMaxTicks = p.size + FOLLOW_SLACK
        trialOuter = p.outerBefore[trialFrom]
        trialPreOuter = if (p.bestOuter > 1 && trialFrom >= p.bestOuter) p.bestPreOuter else Double.MAX_VALUE
        trialModIdx = modIdx
        trialMod = edit
        scratch.copyFrom(p.snaps[trialFrom])
        for (si in modIdx until p.segs.size) {
            val status = runSegment(si, p.segs[si])
            if (status != CONTINUE) return status == ACCEPTED
        }
        return runTail()
    }

    private class SegRun(val si: Int, val seg: Segment, val side: Int, val yawOff: Float, val flags: Int) {
        val goalDive: Boolean get() = (flags and 1) != 0
        val reaim: Boolean get() = (flags and 2) != 0
        val dropSearch: Boolean get() = (flags and 4) != 0
    }

    private fun runSegment(si: Int, seg: Segment): Int {
        if (!seg.isPlain && si != trialModIdx) return replaySpecial(seg)
        val ctx = buildSegRun(si, seg)
        val gStatus = runGround(ctx)
        if (gStatus != CONTINUE) return gStatus
        val wantJump = wantSegmentJump(si, seg)
        if (wantJump && scratch.motion.onGround) {
            val h = steer(ctx, seg.groundRun, ctx.yawOff)
            val status = stepAndCheck(heading = h, isForward = true, side = 0, jump = true, sneak = false)
            if (status != CONTINUE) return status
        }
        if (!seg.hasAir && !wantJump && scratch.motion.onGround) return CONTINUE
        return runAir(ctx, ctx.yawOff + if (si == trialModIdx) trialMod.airYawDelta else 0f)
    }

    private fun buildSegRun(si: Int, seg: Segment): SegRun {
        val isMod = si == trialModIdx
        val side = if (isMod && trialMod.sideOverride != KEEP_SIDE) trialMod.sideOverride else seg.side
        val yawOff = if (isMod) trialMod.yawDelta else 0f
        val flags = (if (isMod && trialMod.goalDive) 1 else 0) or
            (if (si > trialModIdx && trialMod.reaim && si <= trialModIdx + 3) 2 else 0) or
            (if (isMod && trialMod.forceNoJump && seg.jumps) 4 else 0)
        return SegRun(si = si, seg = seg, side = side, yawOff = yawOff, flags = flags)
    }

    private fun wantSegmentJump(si: Int, seg: Segment): Boolean = when {
        si != trialModIdx -> seg.jumps
        trialMod.forceNoJump -> false
        trialMod.forceJump -> true
        else -> seg.jumps
    }

    private fun replaySpecial(seg: Segment): Int {
        val p = plan
        for (t in seg.startTick until seg.endTick) {
            val s = stepAndCheck(
                heading = p.headings[t], isForward = p.forwards[t], side = p.sides[t],
                jump = p.jumps[t], sneak = p.sneaks[t],
            )
            if (s != CONTINUE) return s
        }
        return CONTINUE
    }

    private fun runGround(ctx: SegRun): Int {
        val delta = when (ctx.si) {
            trialModIdx -> trialMod.groundDelta
            trialModIdx + 1 -> trialMod.nextGroundDelta
            else -> 0
        }
        val cap = maxOf(0, ctx.seg.groundRun + delta) + if (ctx.dropSearch) 5 else 0
        var g = 0
        while (g < cap && scratch.motion.onGround) {
            val h = steer(ctx, g, ctx.yawOff)
            val status = stepAndCheck(heading = h, isForward = true, side = ctx.side, jump = false, sneak = false)
            if (status != CONTINUE) return status
            g++
        }
        return CONTINUE
    }

    private fun runAir(ctx: SegRun, yawOff: Float): Int {
        val isMod = ctx.si == trialModIdx
        val airBase = ctx.seg.groundRun + if (ctx.seg.jumps) 1 else 0
        var a = 0
        while (a < 32 && (!scratch.motion.onGround || (a == 0 && ctx.dropSearch))) {
            val fwd = airForward(isMod, ctx.seg, airBase, a)
            val h = steer(ctx, airBase + a, yawOff)
            val stepSide = if (fwd) ctx.side else 0
            val status = stepAndCheck(heading = h, isForward = fwd, side = stepSide, jump = false, sneak = false)
            if (status != CONTINUE) return status
            a++
            if (scratch.motion.onGround) break
        }
        return CONTINUE
    }

    private fun airForward(isMod: Boolean, seg: Segment, airBase: Int, airStep: Int): Boolean {
        val coastEnd = trialMod.coastStart + trialMod.coastLen
        if (isMod && trialMod.coastLen > 0 && airStep in trialMod.coastStart until coastEnd) return false
        return plan.forwards[minOf(seg.startTick + airBase + airStep, seg.endTick - 1)]
    }

    private fun runTail(): Boolean {
        val side = if (prefersStrafe) 1 else 0
        repeat(14) {
            val h = if (trialOuter == 0) course.goalEdgeHeading(scratch.motion) else course.goalHeading(scratch.motion)
            val status = stepAndCheck(heading = h, isForward = true, side = side, jump = false, sneak = false)
            if (status != CONTINUE) return status == ACCEPTED
        }
        return false
    }

    private fun steer(ctx: SegRun, rel: Int, yawOff: Float): Float {
        if (ctx.goalDive) return course.goalEdgeHeading(scratch.motion) + yawOff
        val seg = ctx.seg
        val idx = (seg.startTick + rel).coerceIn(seg.startTick, seg.endTick - 1)
        val base = plan.headings[idx]
        if (!ctx.reaim) return base + yawOff
        val m = scratch.motion
        val dx = seg.targetX - m.x
        val dz = seg.targetZ - m.z
        if (dx * dx + dz * dz < 0.16) return base + yawOff
        val aim = (atan2(-dx, dz) * Mth.RAD_TO_DEG).toFloat()
        return base + Mth.wrapDegrees(aim - base).coerceIn(-10f, 10f) * 0.55f + yawOff
    }

    private fun stepAndCheck(heading: Float, isForward: Boolean, side: Int, jump: Boolean, sneak: Boolean): Int {
        if (trialK >= trialMaxTicks) return REJECTED
        scratch.step(heading = heading, isForward = isForward, side = side, jump = jump, sneak = sneak)
        simulatedTicks++
        val m = scratch.motion
        if (!course.isSafe(m)) return REJECTED
        val idx = trialK - trialFrom
        trail.record(idx, scratch, isForward, sneak)
        if (trialOuter == 0 && course.isInOuterGoal(m)) trialOuter = trialK + 1
        if (trialOuter > plan.bestOuter) return REJECTED
        trialK++
        if (trialK == plan.bestOuter - 1) trialPreOuter = course.outerGoalDistance(m.x, m.y, m.z)
        if (course.isAtGoal(m) && course.canStop(m) && tryAcceptGoal(idx + 1)) return ACCEPTED
        return if (shouldPrune()) REJECTED else CONTINUE
    }

    private fun tryAcceptGoal(tailLen: Int): Boolean {
        val p = plan
        val effOuter = if (trialOuter > 0) trialOuter else trialK
        val strictWin = (effOuter < p.bestOuter && trialK - effOuter <= MAX_FOLLOW_TICKS) ||
            (effOuter == p.bestOuter && trialK < p.size)
        val subWin = !strictWin && effOuter == p.bestOuter && trialK <= p.size &&
            subTickAccepts < 16 && trialPreOuter < p.bestPreOuter - 0.03
        if (!strictWin && !subWin) return false
        if (!strictWin) subTickAccepts++
        load(trail.merge(course.start.motion.position, best.ticks, trialFrom, tailLen), resetStage = strictWin)
        return true
    }

    private fun shouldPrune(): Boolean = when {
        trialOuter == 0 -> trialK >= plan.bestOuter
        trialOuter < plan.bestOuter -> trialK - trialOuter >= MAX_FOLLOW_TICKS || trialK >= plan.size + FOLLOW_SLACK
        else -> trialK >= plan.size
    }

    private companion object {
        const val CONTINUE = 0
        const val REJECTED = -1
        const val ACCEPTED = 1
        const val FINISH_SEGS = 3
        const val MAX_CURVE_EDITS = 24
        const val FOLLOW_SLACK = 7
        const val MAX_FOLLOW_TICKS = 10
        const val UNBOUNDED_RANDOM_TRIALS = 400
        val SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(45)
        val CURVE_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(380)
        val UNBOUNDED_CURVE_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(120)
        val FINISH_YAWS = floatArrayOf(0f, -1.5f, 1.5f, -4f, 4f, -9f, 9f, -16f, 16f)
        val SCHED_YAWS = floatArrayOf(0f, -1.5f, 1.5f, -4f, 4f)
        val COARSE_YAWS = floatArrayOf(-3.5f, 3.5f, -1.5f, 1.5f)
        val FINE_YAWS = floatArrayOf(-0.6f, 0.6f, -0.25f, 0.25f)
    }
}
