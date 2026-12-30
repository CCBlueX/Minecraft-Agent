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

import net.ccbluex.agent.math.Vec3
import java.util.SplittableRandom

/**
 * Splits a [Run] into landing-synchronized hop segments for [Polish], carries compact per-segment edit directives, and
 * holds flat primitive buffers for candidate tail ticks.
 *
 * @agent gemini-4-neon
 */
internal object Schedule {

    const val KEEP_SIDE = 99
    const val FLAG_NO_JUMP = 1
    const val FLAG_FORCE_JUMP = 2
    const val FLAG_GOAL_DIVE = 4
    const val FLAG_REAIM = 8
    private const val SEG_JUMPS = 1
    private const val SEG_AIR = 2
    private const val SEG_PLAIN = 4
    private const val MAX_SEG_LEN = 32

    class Segment(
        val startTick: Int,
        val endTick: Int,
        val groundRun: Int,
        private val flags: Int,
        val side: Int,
        val targetX: Double,
        val targetZ: Double,
    ) {
        val jumps: Boolean get() = (flags and SEG_JUMPS) != 0
        val hasAir: Boolean get() = (flags and SEG_AIR) != 0
        val isPlain: Boolean get() = (flags and SEG_PLAIN) != 0
    }

    data class Edit(
        val groundDelta: Int = 0,
        val nextGroundDelta: Int = 0,
        val yawDelta: Float = 0f,
        val airYawDelta: Float = 0f,
        val sideOverride: Int = KEEP_SIDE,
        val coast: Int = -1,
        val flags: Int = FLAG_REAIM,
    ) {
        val forceNoJump: Boolean get() = (flags and FLAG_NO_JUMP) != 0
        val forceJump: Boolean get() = (flags and FLAG_FORCE_JUMP) != 0
        val goalDive: Boolean get() = (flags and FLAG_GOAL_DIVE) != 0
        val reaim: Boolean get() = (flags and FLAG_REAIM) != 0
        val coastStart: Int get() = if (coast < 0) -1 else coast and 0xFF
        val coastLen: Int get() = if (coast < 0) 0 else coast ushr 8
    }

    class Trail {
        private var yRot = FloatArray(0)
        private var fwd = BooleanArray(0)
        private var side = IntArray(0)
        private var jump = BooleanArray(0)
        private var sneak = BooleanArray(0)
        private var x = DoubleArray(0)
        private var y = DoubleArray(0)
        private var z = DoubleArray(0)

        fun ensure(cap: Int) {
            if (cap <= yRot.size) return
            yRot = FloatArray(cap)
            fwd = BooleanArray(cap)
            side = IntArray(cap)
            jump = BooleanArray(cap)
            sneak = BooleanArray(cap)
            x = DoubleArray(cap)
            y = DoubleArray(cap)
            z = DoubleArray(cap)
        }

        fun record(idx: Int, runner: Runner, isForward: Boolean, isSneaking: Boolean) {
            val m = runner.motion
            yRot[idx] = runner.yRot
            fwd[idx] = isForward
            side[idx] = runner.strafe
            jump[idx] = runner.isJumping
            sneak[idx] = isSneaking
            x[idx] = m.x
            y[idx] = m.y
            z[idx] = m.z
        }

        fun merge(start: Vec3, prefix: List<Tick>, from: Int, tailLen: Int): Run {
            val merged = ArrayList<Tick>(from + tailLen)
            for (i in 0 until from) merged.add(prefix[i])
            for (i in 0 until tailLen) {
                merged.add(
                    Tick(
                        yRot = yRot[i],
                        isForward = fwd[i],
                        strafe = side[i],
                        isJumping = jump[i],
                        position = Vec3(x[i], y[i], z[i]),
                        isSneaking = sneak[i],
                    ),
                )
            }
            return Run.fromTicks(start, merged)
        }
    }

    class Plan(course: Course, run: Run) {
        val ticks: List<Tick> = run.ticks
        val size: Int = ticks.size
        val headings: FloatArray = FloatArray(size) { ticks[it].yRot - ticks[it].strafe * 45f }
        val forwards: BooleanArray = BooleanArray(size) { ticks[it].isForward }
        val sides: IntArray = IntArray(size) { ticks[it].strafe }
        val jumps: BooleanArray = BooleanArray(size) { ticks[it].isJumping }
        val sneaks: BooleanArray = BooleanArray(size) { ticks[it].isSneaking }
        val snaps: Array<Runner> = Array(size + 1) { course.start.copy() }
        val outerBefore: IntArray = IntArray(size + 1)
        val bestOuter: Int = course.outerEntryTick(run)
        val bestPreOuter: Double
        val segs: List<Segment>

        init {
            val runner = course.start.copy()
            var outer = 0
            for (i in 0 until size) {
                snaps[i].copyFrom(runner)
                outerBefore[i] = outer
                runner.replay(ticks[i])
                if (outer == 0 && course.isInOuterGoal(runner.motion)) outer = i + 1
            }
            snaps[size].copyFrom(runner)
            outerBefore[size] = outer
            bestPreOuter = if (bestOuter > 1) {
                val m = snaps[bestOuter - 1].motion
                course.outerGoalDistance(m.x, m.y, m.z)
            } else {
                0.0
            }
            segs = parse(
                snaps = snaps,
                jumps = jumps,
                sides = sides,
                sneaks = sneaks,
                prefersStrafe = course.start.prefersStrafe,
            )
        }
    }

    fun packCoast(start: Int, len: Int): Int = (len shl 8) or (start and 0xFF)

    fun randomEdit(random: SplittableRandom, seg: Segment, isFinish: Boolean, prefersStrafe: Boolean): Edit {
        val mode = random.nextInt(8)
        val yaw = (random.nextDouble(-1.0, 1.0) * if (mode < 4) 3.0 else 9.0).toFloat()
        val flags = randomFlags(mode, seg, isFinish)
        val coast = if (mode == 4) packCoast(maxOf(1, seg.endTick - seg.startTick - 4), 1 + random.nextInt(2)) else -1
        val groundDelta = when {
            mode == 0 && seg.groundRun > 0 -> -1
            mode == 1 -> 1
            else -> 0
        }
        val airYaw = if (mode == 2) (random.nextDouble(-1.0, 1.0) * 5.0).toFloat() else 0f
        val sideOverride = if (prefersStrafe && mode == 5) flipSide(seg.side) else KEEP_SIDE
        return Edit(
            groundDelta = groundDelta,
            nextGroundDelta = if (mode == 1) -1 else 0,
            yawDelta = yaw,
            airYawDelta = airYaw,
            sideOverride = sideOverride,
            coast = coast,
            flags = flags,
        )
    }

    private fun randomFlags(mode: Int, seg: Segment, isFinish: Boolean): Int {
        var flags = FLAG_REAIM
        if (mode == 3 && seg.jumps) flags = flags or FLAG_NO_JUMP
        if (isFinish && mode >= 6) flags = flags or FLAG_GOAL_DIVE
        return flags
    }

    private fun flipSide(side: Int): Int = if (side >= 0) -1 else 1

    fun parse(
        snaps: Array<Runner>,
        jumps: BooleanArray,
        sides: IntArray,
        sneaks: BooleanArray,
        prefersStrafe: Boolean,
    ): List<Segment> {
        val n = jumps.size
        val out = ArrayList<Segment>()
        var t = 0
        while (t < n) {
            val seg = readOne(
                snaps = snaps,
                jumps = jumps,
                sides = sides,
                sneaks = sneaks,
                prefersStrafe = prefersStrafe,
                start = t,
                n = n,
            )
            out.add(seg)
            t = seg.endTick
        }
        return out
    }

    private fun readOne(
        snaps: Array<Runner>,
        jumps: BooleanArray,
        sides: IntArray,
        sneaks: BooleanArray,
        prefersStrafe: Boolean,
        start: Int,
        n: Int,
    ): Segment {
        var t = scanGround(snaps, jumps, start, n)
        val groundRun = t - start
        val segJumps = t < n && snaps[t].motion.onGround && jumps[t]
        if (segJumps) t++
        val airEnd = scanAir(snaps, start, t, n)
        val hasAir = segJumps || airEnd > t
        t = if (airEnd == start) start + 1 else airEnd
        val plain = isPlainRange(snaps, sneaks, start, t)
        val segSide = dominantSide(sides, start, t, prefersStrafe)
        val flags = (if (segJumps) SEG_JUMPS else 0) or (if (hasAir) SEG_AIR else 0) or (if (plain) SEG_PLAIN else 0)
        val endMotion = snaps[t].motion
        return Segment(
            startTick = start,
            endTick = t,
            groundRun = groundRun,
            flags = flags,
            side = segSide,
            targetX = endMotion.x,
            targetZ = endMotion.z,
        )
    }

    private fun scanGround(snaps: Array<Runner>, jumps: BooleanArray, start: Int, n: Int): Int {
        var t = start
        while (t < n && snaps[t].motion.onGround && !jumps[t] && t - start < MAX_SEG_LEN) t++
        return t
    }

    private fun scanAir(snaps: Array<Runner>, start: Int, from: Int, n: Int): Int {
        var t = from
        while (t < n && !snaps[t].motion.onGround && t - start < MAX_SEG_LEN) t++
        return t
    }

    private fun isPlainRange(snaps: Array<Runner>, sneaks: BooleanArray, start: Int, end: Int): Boolean {
        for (i in start until end) {
            val m = snaps[i].motion
            if (m.isInWater || m.isOnClimbable || sneaks[i]) return false
        }
        return true
    }

    private fun dominantSide(sides: IntArray, start: Int, end: Int, prefersStrafe: Boolean): Int {
        var side = if (prefersStrafe) 1 else 0
        for (i in start until end) {
            if (sides[i] != 0) side = sides[i]
        }
        return side
    }
}
