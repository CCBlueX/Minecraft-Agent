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
import net.ccbluex.agent.pathfinder.run.Dual.Objective
import net.ccbluex.agent.pathfinder.run.Schedule.Plan
import net.ccbluex.agent.pathfinder.run.Schedule.Trail
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Fits continuous horizontal trajectories via [Dual] over a fixed or shortened vertical beat schedule, tracks the
 * resulting curve into exact discrete [Runner.step] ticks, and verifies safety and stopping through [Course].
 *
 * @agent gemini-4-neon
 */
internal class CurveFit(private val course: Course) {

    var simulatedTicks = 0
        private set

    private val prefersStrafe = course.start.prefersStrafe
    private val scratch = course.start.copy()
    private val trail = Trail()
    private val bounds = CurveBounds(course)

    /**
     * Tries continuous corner-cutting, ground-tick drop, downward jump-to-drop replacement, or two-hop merge at [idx].
     */
    fun trySegment(plan: Plan, idx: Int, deadline: Long): Run? {
        if (idx == plan.segs.size) return solve(plan, dropTick = -1, deadline = deadline)
        val seg = plan.segs[idx]
        if (!seg.isPlain) return null
        var improved = if (seg.groundRun > 0) solve(plan, dropTick = seg.startTick, deadline = deadline) else null
        val startY = plan.snaps[seg.startTick].motion.y
        val endY = plan.snaps[seg.endTick].motion.y
        if (improved == null && seg.jumps && seg.hasAir && endY <= startY - 0.4) {
            improved = solveHopEdit(
                plan = plan, fromTick = seg.startTick, toTick = seg.endTick,
                groundRun = seg.groundRun, jumps = false, deadline = deadline,
            )
        }
        val next = plan.segs.getOrNull(idx + 1)
        if (improved == null && next != null && next.isPlain && seg.jumps && next.endTick - seg.startTick <= 28) {
            improved = solveHopEdit(
                plan = plan, fromTick = seg.startTick, toTick = next.endTick,
                groundRun = seg.groundRun, jumps = true, deadline = deadline,
            )
        }
        return improved
    }

    /**
     * Tries to tighten [plan] continuously so it enters the outer goal zone strictly earlier than [plan.bestOuter].
     * Pass [dropTick] >= 0 to delete one grounded tick at that absolute index before solving.
     */
    fun solve(plan: Plan, dropTick: Int = -1, deadline: Long = Long.MAX_VALUE): Run? {
        if (course.start.motion.traits.mechanics == Mechanics.V1_8) return null
        val targetOuter = plan.bestOuter - 1
        if (targetOuter < 4) return null
        val bp = BeatPlan.fromPlan(course, plan, targetOuter, dropTick) ?: return null
        return solveBeatPlan(plan, bp, deadline)
    }

    /**
     * Replaces ticks `[fromTick, toTick)` with a synthesized drop or merged jump and solves all headings jointly.
     */
    fun solveHopEdit(
        plan: Plan,
        fromTick: Int,
        toTick: Int,
        groundRun: Int,
        jumps: Boolean,
        deadline: Long = Long.MAX_VALUE,
    ): Run? {
        if (course.start.motion.traits.mechanics == Mechanics.V1_8) return null
        val bp = BeatPlan.fromHopEdit(
            course = course, plan = plan, fromTick = fromTick, toTick = toTick,
            groundRun = groundRun, wantJump = jumps,
        ) ?: return null
        return solveBeatPlan(plan, bp, deadline)
    }

    private fun solveBeatPlan(plan: Plan, bp: BeatPlan, deadline: Long): Run? {
        if (bp.ticks < 3) return null
        val s0 = plan.snaps[bp.winStart].motion
        val entryFace = goalEntryFace(bp)
        val objective = goalObjective(bp.ticks, entryFace)
        val dual = Dual(
            steps = bp.steps, startX = s0.x, startZ = s0.z, goal = objective,
            startVx = s0.deltaX, startVz = s0.deltaZ,
        )
        bounds.clear()
        addGoalSides(bp.ticks, entryFace)
        bounds.seedSupports(bp)
        return runLoop(plan = plan, bp = bp, dual = dual, objective = objective, deadline = deadline)
    }

    private fun runLoop(plan: Plan, bp: BeatPlan, dual: Dual, objective: Objective, deadline: Long): Run? {
        var blur = 0.1
        var nextBlur = 0.01
        var repairing = false
        for (pass in 0 until MAX_PASSES) {
            if (isExpired(deadline)) break
            val solved = dual.solve(
                halves = bounds.halves, forces = bounds.forces,
                firstBlur = blur, lastBlur = nextBlur, least = -0.025,
            ) ?: break
            val curve = dual.curve()
            val added = bounds.addViolations(bp, curve, margin = CurveBounds.MARGIN)
            val progress = objective.progress(curve.px[bp.ticks], curve.pz[bp.ticks], 0.0, 0.0)
            val ready = added == 0 && nextBlur <= FINE_BLUR
            if (ready) repairing = true
            val before = bounds.halves.size
            if (shouldTrack(ready = ready, pass = pass, solved = solved, progress = progress)) {
                tryTrackAndRepair(plan, bp, curve)?.let { return it }
            }
            if (ready && (progress < -0.03 || bounds.halves.size == before)) break
            if (!repairing && pass < PRUNE_UNTIL) bounds.pruneInactive(curve, bp.ticks)
            blur = nextBlur
            nextBlur = maxOf(nextBlur * 0.05, FINE_BLUR)
        }
        return null
    }

    private fun isExpired(deadline: Long): Boolean = deadline != Long.MAX_VALUE && System.nanoTime() >= deadline

    private fun shouldTrack(ready: Boolean, pass: Int, solved: Boolean, progress: Double): Boolean =
        progress >= -0.03 && (ready || (pass >= MAX_PASSES - 2 && solved))

    private fun goalEntryFace(bp: BeatPlan): Int {
        val ref = maxOf(0, bp.ticks - 4)
        val gx = bp.guideX[ref]
        val gz = bp.guideZ[ref]
        val d0 = course.outerMinX - gx
        val d1 = gx - course.outerMaxX
        val d2 = course.outerMinZ - gz
        val d3 = gz - course.outerMaxZ
        var best = 0
        var bestVal = d0
        if (d1 > bestVal) {
            bestVal = d1
            best = 1
        }
        if (d2 > bestVal) {
            bestVal = d2
            best = 2
        }
        if (d3 > bestVal) best = 3
        return best
    }

    private fun goalObjective(at: Int, face: Int): Objective = when (face) {
        0 -> Objective(at = at, posX = 1.0, posZ = 0.0, bound = course.outerMinX + GOAL_INSET)
        1 -> Objective(at = at, posX = -1.0, posZ = 0.0, bound = -(course.outerMaxX - GOAL_INSET))
        2 -> Objective(at = at, posX = 0.0, posZ = 1.0, bound = course.outerMinZ + GOAL_INSET)
        else -> Objective(at = at, posX = 0.0, posZ = -1.0, bound = -(course.outerMaxZ - GOAL_INSET))
    }

    private fun addGoalSides(at: Int, face: Int) {
        if (face != 0) bounds.addHalf(at, 0, -1.0, -(course.outerMinX + GOAL_INSET))
        if (face != 1) bounds.addHalf(at, 0, 1.0, course.outerMaxX - GOAL_INSET)
        if (face != 2) bounds.addHalf(at, 1, -1.0, -(course.outerMinZ + GOAL_INSET))
        if (face != 3) bounds.addHalf(at, 1, 1.0, course.outerMaxZ - GOAL_INSET)
    }

    private fun tryTrackAndRepair(plan: Plan, bp: BeatPlan, curve: Dual.Curve): Run? {
        trail.ensure(bp.ticks + TAIL_TICKS + 6)
        for (full in FULL_THRESHOLDS) trackOnce(plan, bp, curve, full)?.let { return it }
        return null
    }

    private fun trackOnce(plan: Plan, bp: BeatPlan, curve: Dual.Curve, fullThresh: Double): Run? {
        scratch.copyFrom(plan.snaps[bp.winStart])
        var outer = plan.outerBefore[bp.winStart]
        val m = scratch.motion
        for (t in 0 until bp.ticks) {
            val prevX = m.x
            val prevZ = m.z
            val cmd = trackStep(bp = bp, curve = curve, t = t, m = m, fullThresh = fullThresh)
            scratch.step(heading = cmd.heading, isForward = cmd.forward, side = cmd.side, jump = bp.isJump(t))
            simulatedTicks++
            if (!course.isSafe(m)) {
                repairHit(bp = bp, t = t, m = m, px = m.x, pz = m.z)
                return null
            }
            trail.record(t, scratch, cmd.forward, isSneaking = false)
            val absTick = bp.winStart + t + 1
            if (outer == 0 && course.isInOuterGoal(m)) outer = absTick
            checkGoalAt(plan = plan, winStart = bp.winStart, idx = t + 1, outer = outer)?.let { return it }
            if (isTrackedOffBeat(bp = bp, curve = curve, t = t, prevX = prevX, prevZ = prevZ)) return null
        }
        return finishTail(plan, bp.winStart, bp.ticks, outer)
    }

    private fun isTrackedOffBeat(bp: BeatPlan, curve: Dual.Curve, t: Int, prevX: Double, prevZ: Double): Boolean {
        val m = scratch.motion
        if (t + 1 >= bp.ticks) return false
        val y = bp.beatY[t + 1]
        if (abs(m.y - y) > 0.05) {
            if (bp.isGround(t + 1) && y <= bp.beatY[t] + 0.01 && t > 0) {
                bounds.checkSupport(bp = bp, t = t, px = prevX, y = y, pz = prevZ, margin = CurveBounds.MARGIN * 5.0)
            } else {
                bounds.checkSupport(bp = bp, t = t + 1, px = m.x, y = y, pz = m.z, margin = CurveBounds.MARGIN * 5.0)
            }
            return true
        }
        if (m.horizontalCollision) {
            repairWall(bp = bp, curve = curve, t = t, prevX = prevX, prevZ = prevZ)
            return true
        }
        return false
    }

    private fun repairHit(bp: BeatPlan, t: Int, m: PlayerMotion, px: Double, pz: Double) {
        val y = bp.beatY[t + 1]
        bounds.checkObstacles(
            bp = bp, t = t + 1, px = px, pz = pz,
            lowY = minOf(bp.beatY[t], y), highY = maxOf(bp.beatY[t], y), margin = CurveBounds.MARGIN * 5.0,
        )
        if (px != m.x || pz != m.z) {
            bounds.checkObstacles(
                bp = bp, t = t + 1, px = m.x, pz = m.z,
                lowY = minOf(bp.beatY[t], y), highY = maxOf(bp.beatY[t], y), margin = CurveBounds.MARGIN * 5.0,
            )
        }
    }

    private fun repairWall(bp: BeatPlan, curve: Dual.Curve, t: Int, prevX: Double, prevZ: Double) {
        val m = scratch.motion
        val y = bp.beatY[t + 1]
        val lo = minOf(bp.beatY[t], y)
        val hi = maxOf(bp.beatY[t], y)
        val rm = CurveBounds.MARGIN * 6.0
        val cx = curve.px[t + 1]
        val cz = curve.pz[t + 1]
        bounds.checkObstacles(bp = bp, t = t + 1, px = m.x, pz = m.z, lowY = lo, highY = hi, margin = rm)
        bounds.checkObstacles(bp = bp, t = t + 1, px = cx, pz = cz, lowY = lo, highY = hi, margin = rm)
        bounds.checkObstacles(bp = bp, t = t + 1, px = prevX, pz = cz, lowY = lo, highY = hi, margin = rm)
        bounds.checkObstacles(bp = bp, t = t + 1, px = cx, pz = prevZ, lowY = lo, highY = hi, margin = rm)
    }

    private fun checkGoalAt(plan: Plan, winStart: Int, idx: Int, outer: Int): Run? {
        val m = scratch.motion
        if (!course.isAtGoal(m)) return null
        val absTick = winStart + idx
        if (course.canStop(m) && isImprovement(plan, outer, absTick)) {
            return trail.merge(course.start.motion.position, plan.ticks, winStart, idx)
        }
        return tryBrakeTail(plan, winStart, idx, outer)
    }

    private fun finishTail(plan: Plan, winStart: Int, fromIdx: Int, initOuter: Int): Run? {
        var outer = initOuter
        val m = scratch.motion
        val side = if (prefersStrafe) 1 else 0
        for (extra in 0 until TAIL_TICKS) {
            val h = if (outer == 0) course.goalEdgeHeading(m) else course.goalHeading(m)
            scratch.step(heading = h, isForward = true, side = side, jump = false)
            simulatedTicks++
            if (!course.isSafe(m)) return null
            val idx = fromIdx + extra
            trail.record(idx, scratch, isForward = true, isSneaking = false)
            val absTick = winStart + idx + 1
            if (outer == 0 && course.isInOuterGoal(m)) outer = absTick
            if (outer > plan.bestOuter || (outer == 0 && absTick >= plan.bestOuter)) return null
            checkGoalAt(plan = plan, winStart = winStart, idx = idx + 1, outer = outer)?.let { return it }
        }
        return null
    }

    private fun tryBrakeTail(plan: Plan, winStart: Int, fromIdx: Int, outer: Int): Run? {
        val saved = scratch.copy()
        val m = scratch.motion
        for (b in 0 until 5) {
            scratch.step(heading = scratch.yRot, isForward = false, side = 0, jump = false)
            simulatedTicks++
            if (!course.isSafe(m)) break
            val idx = fromIdx + b
            trail.record(idx, scratch, isForward = false, isSneaking = false)
            val absTick = winStart + idx + 1
            if (course.isAtGoal(m) && course.canStop(m) && isImprovement(plan, outer, absTick)) {
                return trail.merge(course.start.motion.position, plan.ticks, winStart, idx + 1)
            }
        }
        scratch.copyFrom(saved)
        return null
    }

    private fun isImprovement(plan: Plan, outer: Int, total: Int): Boolean {
        val effOuter = if (outer > 0) outer else total
        return (effOuter < plan.bestOuter && total - effOuter <= MAX_FOLLOW_TICKS) ||
            (effOuter == plan.bestOuter && total < plan.size)
    }

    private class StepCmd(val heading: Float, val forward: Boolean, val side: Int)

    private fun trackStep(bp: BeatPlan, curve: Dual.Curve, t: Int, m: PlayerMotion, fullThresh: Double): StepCmd {
        var glide = 0.0
        for (k in minOf(t + HORIZON, bp.ticks) - 1 downTo t) glide = 1.0 + bp.steps[k].kept * glide
        val force = bp.steps[t].push * glide
        val bx = (m.x - curve.px[t]) + glide * (m.deltaX - curve.vx[t])
        val bz = (m.z - curve.pz[t]) + glide * (m.deltaZ - curve.vz[t])
        val wx = curve.ux[t] - if (force > 1.0E-6) (bx / force).coerceIn(-1.0, 1.0) else 0.0
        val wz = curve.uz[t] - if (force > 1.0E-6) (bz / force).coerceIn(-1.0, 1.0) else 0.0
        val baseYaw = (atan2(-wx, wz) * Mth.RAD_TO_DEG).toFloat()
        val jump = bp.isJump(t)
        val side = pickSide(baseYaw, if (jump) 0 else bp.sides[t])
        if (hypot(curve.ux[t], curve.uz[t]) >= fullThresh || jump) {
            return StepCmd(baseYaw, forward = true, side = side)
        }
        val swing = (acos(minOf(hypot(wx, wz), 1.0)) * Mth.RAD_TO_DEG).toFloat()
        return bestWeaveCmd(
            baseYaw = baseYaw, swing = swing, bx = bx, bz = bz,
            force = force, curve = curve, t = t,
        ).let { cmd ->
            StepCmd(cmd.heading, forward = cmd.forward, side = if (cmd.forward) pickSide(cmd.heading, side) else 0)
        }
    }

    private fun bestWeaveCmd(
        baseYaw: Float,
        swing: Float,
        bx: Double,
        bz: Double,
        force: Double,
        curve: Dual.Curve,
        t: Int,
    ): StepCmd {
        var bestErr = Double.MAX_VALUE
        var bestYaw = baseYaw
        var bestFwd = true
        val ux = curve.ux[t]
        val uz = curve.uz[t]
        for (opt in 0..3) {
            val fwd = opt < 3
            val yaw = when (opt) {
                1 -> baseYaw + swing
                2 -> baseYaw - swing
                else -> baseYaw
            }
            val rad = yaw * Mth.DEG_TO_RAD.toDouble()
            val ex = bx + force * ((if (fwd) -sin(rad) else 0.0) - ux)
            val ez = bz + force * ((if (fwd) cos(rad) else 0.0) - uz)
            val err = ex * ex + ez * ez
            if (err < bestErr) {
                bestErr = err
                bestYaw = yaw
                bestFwd = fwd
            }
        }
        return StepCmd(bestYaw, forward = bestFwd, side = 0)
    }

    private fun pickSide(heading: Float, preferred: Int): Int {
        if (preferred == 0) return 0
        val turn = abs(Mth.wrapDegrees(heading + preferred * 45f - scratch.yRot))
        if (turn <= 85f) return preferred
        return if (abs(Mth.wrapDegrees(heading - preferred * 45f - scratch.yRot)) < turn) -preferred else preferred
    }

    private companion object {
        const val MAX_PASSES = 18
        const val PRUNE_UNTIL = 10
        const val FINE_BLUR = 2.0E-5
        const val GOAL_INSET = 0.004
        const val HORIZON = 8
        const val TAIL_TICKS = 10
        const val MAX_FOLLOW_TICKS = 10
        val FULL_THRESHOLDS = doubleArrayOf(1.0, 0.96, 0.88, 0.65)
    }
}
