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

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Primal-dual interior-point solver for linearized horizontal player trajectories under unit-disc per-tick controls
 * (`||u_t|| <= 1`) and axis-aligned half-space obstacle/support/goal constraints (`sign * pos[at][axis] <= bound`).
 *
 * @agent gemini-4-neon
 */
internal class Dual(
    private val steps: Array<MotionStep>,
    private val startX: Double,
    private val startZ: Double,
    private val goal: Objective,
    private val startVx: Double = 0.0,
    private val startVz: Double = 0.0,
) {

    class MotionStep(val push: Double, val kept: Double)

    class Half(val at: Int, val axis: Int, val sign: Double, val bound: Double) {
        fun slack(px: Double, pz: Double): Double = bound - sign * if (axis == 0) px else pz
    }

    class Objective(
        val at: Int,
        val posX: Double,
        val posZ: Double,
        val speedX: Double = 0.0,
        val speedZ: Double = 0.0,
        val bound: Double = 0.0,
    ) {
        fun progress(px: Double, pz: Double, vx: Double, vz: Double): Double =
            posX * px + posZ * pz + speedX * vx + speedZ * vz - bound
    }

    class Force(weight: Double) {
        var weight = weight.coerceIn(1.0E-3, HEAVIEST - 1.0E-3)
        var room = 0.0
        var over = 0.0

        fun start(slack: Double, blur: Double) {
            val least = maxOf(sqrt(blur), 1.0E-3)
            weight = weight.coerceIn(1.0E-3, HEAVIEST - 1.0E-3)
            room = maxOf(slack, 0.0) + least
            over = maxOf(-slack, 0.0) + least
        }
    }

    class Curve(
        val px: DoubleArray,
        val pz: DoubleArray,
        val vx: DoubleArray,
        val vz: DoubleArray,
        val ux: DoubleArray,
        val uz: DoubleArray,
    )

    private val ticks = goal.at
    private val freeX = DoubleArray(ticks + 1)
    private val freeZ = DoubleArray(ticks + 1)
    private val driftVx: Double
    private val driftVz: Double
    private val fade = DoubleArray(ticks)
    private val reach = arrayOfNulls<DoubleArray>(ticks + 1)
    private val ux = DoubleArray(ticks)
    private val uz = DoubleArray(ticks)
    private val discW = DoubleArray(ticks) { 1.0 }
    private val curPx = DoubleArray(ticks + 1)
    private val curPz = DoubleArray(ticks + 1)
    private val curVx = DoubleArray(ticks + 1)
    private val curVz = DoubleArray(ticks + 1)
    private val pullX = DoubleArray(ticks)
    private val pullZ = DoubleArray(ticks)
    private val turnX = DoubleArray(ticks)
    private val turnZ = DoubleArray(ticks)
    private val dUx = DoubleArray(ticks)
    private val dUz = DoubleArray(ticks)
    private val dDw = DoubleArray(ticks)
    private val schur = Schur.Workspace(ticks)

    private var activeHalves: List<Half> = emptyList()
    private var activeForces: List<Force> = emptyList()
    private var hReach: Array<DoubleArray> = emptyArray()
    private var dRoom = DoubleArray(0)
    private var dOver = DoubleArray(0)

    init {
        val zeros = DoubleArray(ticks)
        rollout(cx = zeros, cz = zeros, px = freeX, pz = freeZ, vx = curVx, vz = curVz)
        driftVx = curVx[ticks]
        driftVz = curVz[ticks]
        var kept = 1.0
        for (t in ticks - 1 downTo 0) {
            kept *= steps[t].kept
            fade[t] = steps[t].push * kept
        }
        prepare(ticks)
    }

    private fun prepare(at: Int): DoubleArray {
        reach[at]?.let { return it }
        val r = DoubleArray(at)
        var next = 0.0
        for (t in at - 1 downTo 0) {
            val s = steps[t]
            next = 1.0 + s.kept * next
            r[t] = next * s.push
        }
        reach[at] = r
        return r
    }

    fun curve(): Curve {
        val px = DoubleArray(ticks + 1)
        val pz = DoubleArray(ticks + 1)
        val vx = DoubleArray(ticks + 1)
        val vz = DoubleArray(ticks + 1)
        rollout(cx = ux, cz = uz, px = px, pz = pz, vx = vx, vz = vz)
        return Curve(px = px, pz = pz, vx = vx, vz = vz, ux = ux.copyOf(), uz = uz.copyOf())
    }

    /**
     * Solves for unit-disc controls optimizing [goal] under [halves] with soft multipliers [forces]. Returns `null` if
     * the dual upper bound drops below [least] (proven infeasible), `true` if converged, `false` if round-capped.
     */
    fun solve(
        halves: List<Half>,
        forces: List<Force>,
        firstBlur: Double = 0.1,
        lastBlur: Double = 1.0E-5,
        least: Double = Double.NEGATIVE_INFINITY,
    ): Boolean? {
        activeHalves = halves
        activeForces = forces
        hReach = Array(halves.size) { prepare(halves[it].at) }
        schur.ensure(halves)
        if (dRoom.size < halves.size) {
            dRoom = DoubleArray(halves.size)
            dOver = DoubleArray(halves.size)
        }
        initInterior(firstBlur)
        var blur = firstBlur
        repeat(ROUNDS) {
            computePulls()
            if (least > Double.NEGATIVE_INFINITY && dualBound() < least) return null
            if (maxResidual() < EXACT && spread() < 2.0 * lastBlur) return true
            val scale = newtonStep(blur)
            rollout(cx = ux, cz = uz, px = curPx, pz = curPz, vx = curVx, vz = curVz)
            val shrink = when {
                scale > 0.9 -> 0.1
                scale > 0.5 -> 0.3
                else -> 0.8
            }
            blur = maxOf(spread() * shrink, lastBlur)
        }
        return false
    }

    private fun initInterior(firstBlur: Double) {
        rollout(cx = ux, cz = uz, px = curPx, pz = curPz, vx = curVx, vz = curVz)
        for (i in activeHalves.indices) {
            val h = activeHalves[i]
            activeForces[i].start(h.slack(curPx[h.at], curPz[h.at]), firstBlur)
        }
        val maxCtrl = 1.0 - minOf(firstBlur, 0.1)
        for (t in 0 until ticks) {
            val len = hypot(ux[t], uz[t])
            if (len > maxCtrl) {
                val s = maxCtrl / len
                ux[t] *= s
                uz[t] *= s
            }
        }
        computePulls()
        for (t in 0 until ticks) discW[t] = maxOf(hypot(pullX[t], pullZ[t]), firstBlur / discRoom(t))
    }

    private fun discRoom(t: Int): Double = 0.5 * (1.0 - ux[t] * ux[t] - uz[t] * uz[t])

    private fun computePulls() {
        val gReach = reach[ticks] ?: prepare(ticks)
        for (t in 0 until ticks) {
            pullX[t] = goal.posX * gReach[t] + goal.speedX * fade[t]
            pullZ[t] = goal.posZ * gReach[t] + goal.speedZ * fade[t]
        }
        for (i in activeHalves.indices) {
            val h = activeHalves[i]
            val w = activeForces[i].weight * h.sign
            val r = hReach[i]
            val target = if (h.axis == 0) pullX else pullZ
            for (t in 0 until h.at) target[t] -= w * r[t]
        }
    }

    private fun dualBound(): Double {
        var sum = goal.progress(freeX[ticks], freeZ[ticks], driftVx, driftVz)
        for (i in activeHalves.indices) {
            val h = activeHalves[i]
            sum += activeForces[i].weight * h.slack(freeX[h.at], freeZ[h.at])
        }
        for (t in 0 until ticks) sum += hypot(pullX[t], pullZ[t])
        return sum
    }

    private fun maxResidual(): Double {
        var worst = 0.0
        for (t in 0 until ticks) {
            val w = discW[t]
            worst = maxOf(worst, abs(pullX[t] - w * ux[t]), abs(pullZ[t] - w * uz[t]))
        }
        for (i in activeHalves.indices) {
            val h = activeHalves[i]
            val f = activeForces[i]
            worst = maxOf(worst, abs(h.slack(curPx[h.at], curPz[h.at]) - f.room + f.over))
        }
        return worst
    }

    private fun spread(): Double {
        var sum = 0.0
        for (t in 0 until ticks) sum += discW[t] * discRoom(t)
        for (i in activeForces.indices) {
            val f = activeForces[i]
            sum += f.weight * f.room + (HEAVIEST - f.weight) * f.over
        }
        return sum / (ticks + 2 * activeForces.size)
    }

    private fun newtonStep(blur: Double): Double {
        Schur.buildDiscBlocks(
            ws = schur, ux = ux, uz = uz, discW = discW, pullX = pullX, pullZ = pullZ, blur = blur,
        )
        Schur.assembleAndSolve(
            ws = schur, halves = activeHalves, forces = activeForces,
            hReach = hReach, curPx = curPx, curPz = curPz, blur = blur,
        )
        val count = activeHalves.size
        turnX.fill(0.0)
        turnZ.fill(0.0)
        for (i in 0 until count) {
            val h = activeHalves[i]
            val w = schur.change[i] * h.sign
            val r = hReach[i]
            val target = if (h.axis == 0) turnX else turnZ
            for (t in 0 until h.at) target[t] -= w * r[t]
        }
        val scale = computeStepScale(count, blur)
        applyUpdates(scale, count, blur)
        return scale
    }

    private fun computeStepScale(count: Int, blur: Double): Double {
        var scale = 1.0
        for (t in 0 until ticks) {
            val room = discRoom(t)
            val dx = schur.b00[t] * turnX[t] + schur.b01[t] * turnZ[t] - schur.shiftX[t]
            val dz = schur.b01[t] * turnX[t] + schur.b11[t] * turnZ[t] - schur.shiftZ[t]
            val dw = (blur - discW[t] * room + discW[t] * (ux[t] * dx + uz[t] * dz)) / room
            dUx[t] = dx
            dUz[t] = dz
            dDw[t] = dw
            scale = limitScale(scale, discW[t], dw)
        }
        for (i in 0 until count) {
            val f = activeForces[i]
            val dc = schur.change[i]
            val left = HEAVIEST - f.weight
            val dr = blur / f.weight - f.room - f.room / f.weight * dc
            val dv = blur / left - f.over + f.over / left * dc
            dRoom[i] = dr
            dOver[i] = dv
            scale = limitScale(limitScale(scale, f.weight, dc), left, -dc)
            scale = limitScale(limitScale(scale, f.room, dr), f.over, dv)
        }
        return clampDiscScale(scale)
    }

    private fun clampDiscScale(initial: Double): Double {
        var scale = initial
        for (t in 0 until ticks) {
            val room = discRoom(t)
            val least = room * (1.0 - KEEP)
            val nx = ux[t] + scale * dUx[t]
            val nz = uz[t] + scale * dUz[t]
            if (0.5 * (1.0 - nx * nx - nz * nz) < least) {
                val a = 0.5 * (dUx[t] * dUx[t] + dUz[t] * dUz[t])
                val b = ux[t] * dUx[t] + uz[t] * dUz[t]
                if (a > 0.0) {
                    scale = minOf(scale, (sqrt(maxOf(b * b - 4.0 * a * (least - room), 0.0)) - b) / (2.0 * a))
                }
            }
        }
        return scale
    }

    private fun applyUpdates(scale: Double, count: Int, blur: Double) {
        val maxLen = 1.0 - TIGHTEST
        for (t in 0 until ticks) {
            var nx = ux[t] + scale * dUx[t]
            var nz = uz[t] + scale * dUz[t]
            val len = hypot(nx, nz)
            if (len > maxLen) {
                val s = maxLen / len
                nx *= s
                nz *= s
            }
            ux[t] = nx
            uz[t] = nz
            discW[t] = maxOf(discW[t] + scale * dDw[t], CENTRAL * blur / discRoom(t))
        }
        for (i in 0 until count) {
            val f = activeForces[i]
            f.weight = (f.weight + scale * schur.change[i]).coerceIn(1.0E-9, HEAVIEST - 1.0E-9)
            val left = HEAVIEST - f.weight
            f.room = maxOf(f.room + scale * dRoom[i], CENTRAL * blur / f.weight)
            f.over = maxOf(f.over + scale * dOver[i], CENTRAL * blur / left)
        }
    }

    private fun limitScale(scale: Double, value: Double, delta: Double): Double =
        if (value + delta * scale < value * (1.0 - KEEP)) -value * KEEP / delta else scale

    private fun rollout(
        cx: DoubleArray,
        cz: DoubleArray,
        px: DoubleArray,
        pz: DoubleArray,
        vx: DoubleArray,
        vz: DoubleArray,
    ) {
        var x = startX
        var z = startZ
        var sx = startVx
        var sz = startVz
        px[0] = x
        pz[0] = z
        vx[0] = sx
        vz[0] = sz
        for (t in 0 until ticks) {
            val m = steps[t]
            val pushX = sx + m.push * cx[t]
            val pushZ = sz + m.push * cz[t]
            x += pushX
            z += pushZ
            sx = m.kept * pushX
            sz = m.kept * pushZ
            px[t + 1] = x
            pz[t + 1] = z
            vx[t + 1] = sx
            vz[t + 1] = sz
        }
    }

    companion object {
        const val HEAVIEST = 12.0
        private const val ROUNDS = 50
        private const val EXACT = 1.0E-5
        private const val KEEP = 0.98
        private const val TIGHTEST = 1.0E-12
        private const val CENTRAL = 1.0E-3
    }
}
