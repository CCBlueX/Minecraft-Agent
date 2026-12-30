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

import net.ccbluex.agent.pathfinder.run.Dual.Force
import net.ccbluex.agent.pathfinder.run.Dual.Half
import kotlin.math.sqrt

/**
 * Schur complement assembly and symmetric positive-definite Cholesky linear solver used by [Dual].
 *
 * @agent gemini-4-neon
 */
internal object Schur {

    class Workspace(val ticks: Int) {
        val b00 = DoubleArray(ticks)
        val b01 = DoubleArray(ticks)
        val b11 = DoubleArray(ticks)
        val shiftX = DoubleArray(ticks)
        val shiftZ = DoubleArray(ticks)
        var matrix = DoubleArray(0)
        var change = DoubleArray(0)
        var bentX: Array<DoubleArray> = emptyArray()
        var bentZ: Array<DoubleArray> = emptyArray()

        fun ensure(halves: List<Half>) {
            val count = halves.size
            if (matrix.size < count * count) matrix = DoubleArray(count * count)
            if (change.size < count) change = DoubleArray(count)
            bentX = Array(count) { DoubleArray(halves[it].at) }
            bentZ = Array(count) { DoubleArray(halves[it].at) }
        }
    }

    fun buildDiscBlocks(
        ws: Workspace,
        ux: DoubleArray,
        uz: DoubleArray,
        discW: DoubleArray,
        pullX: DoubleArray,
        pullZ: DoubleArray,
        blur: Double,
    ) {
        for (t in 0 until ws.ticks) {
            val x = ux[t]
            val z = uz[t]
            val room = 0.5 * (1.0 - x * x - z * z)
            val w = discW[t]
            val invW = 1.0 / w
            val whole = 1.0 / (room + x * x + z * z)
            val m00 = (1.0 - x * x * whole) * invW
            val m01 = -x * z * whole * invW
            val m11 = (1.0 - z * z * whole) * invW
            ws.b00[t] = m00
            ws.b01[t] = m01
            ws.b11[t] = m11
            val lack = (blur - w * room) / room
            val hx = x * lack - (pullX[t] - w * x)
            val hz = z * lack - (pullZ[t] - w * z)
            ws.shiftX[t] = m00 * hx + m01 * hz
            ws.shiftZ[t] = m01 * hx + m11 * hz
        }
    }

    fun assembleAndSolve(
        ws: Workspace,
        halves: List<Half>,
        forces: List<Force>,
        hReach: Array<DoubleArray>,
        curPx: DoubleArray,
        curPz: DoubleArray,
        blur: Double,
    ) {
        val count = halves.size
        if (count == 0) return
        computeBent(ws, halves, hReach)
        for (row in 0 until count) {
            fillRow(ws = ws, halves = halves, forces = forces, hReach = hReach, row = row)
            val h = halves[row]
            val f = forces[row]
            val left = Dual.HEAVIEST - f.weight
            ws.change[row] = blur / f.weight - blur / left - h.slack(curPx[h.at], curPz[h.at]) -
                h.sign * dotShift(ws, h, hReach[row])
        }
        choleskySolve(ws.matrix, ws.change, count)
    }

    private fun computeBent(ws: Workspace, halves: List<Half>, hReach: Array<DoubleArray>) {
        for (i in halves.indices) {
            val h = halves[i]
            val r = hReach[i]
            val bx = ws.bentX[i]
            val bz = ws.bentZ[i]
            val isX = h.axis == 0
            for (t in 0 until h.at) {
                val sr = h.sign * r[t]
                bx[t] = sr * if (isX) ws.b00[t] else ws.b01[t]
                bz[t] = sr * if (isX) ws.b01[t] else ws.b11[t]
            }
        }
    }

    private fun fillRow(
        ws: Workspace,
        halves: List<Half>,
        forces: List<Force>,
        hReach: Array<DoubleArray>,
        row: Int,
    ) {
        val count = halves.size
        val rowBase = row * count
        val bx = ws.bentX[row]
        val bz = ws.bentZ[row]
        for (col in 0..row) {
            val other = halves[col]
            val bVec = if (other.axis == 0) bx else bz
            val oReach = hReach[col]
            var sum = 0.0
            for (t in 0 until minOf(bVec.size, oReach.size)) sum += bVec[t] * oReach[t]
            ws.matrix[rowBase + col] = sum * other.sign
        }
        val f = forces[row]
        ws.matrix[rowBase + row] += f.room / f.weight + f.over / (Dual.HEAVIEST - f.weight)
    }

    private fun dotShift(ws: Workspace, h: Half, reach: DoubleArray): Double {
        val sh = if (h.axis == 0) ws.shiftX else ws.shiftZ
        var shifted = 0.0
        for (t in 0 until h.at) shifted += reach[t] * sh[t]
        return shifted
    }

    /**
     * Solves symmetric positive-definite `matrix * x = right` in place via Cholesky factorization, reading only the
     * lower triangle of [matrix].
     */
    fun choleskySolve(matrix: DoubleArray, right: DoubleArray, count: Int) {
        for (row in 0 until count) {
            val rowBase = row * count
            for (col in 0 until row) {
                val colBase = col * count
                var held = 0.0
                for (k in 0 until col) held += matrix[rowBase + k] * matrix[colBase + k]
                matrix[rowBase + col] = (matrix[rowBase + col] - held) / matrix[colBase + col]
            }
            var diagSum = 0.0
            for (k in 0 until row) diagSum += matrix[rowBase + k] * matrix[rowBase + k]
            val diag = sqrt(maxOf(matrix[rowBase + row] - diagSum, 1.0E-12))
            matrix[rowBase + row] = diag
            var rhsSum = 0.0
            for (k in 0 until row) rhsSum += matrix[rowBase + k] * right[k]
            right[row] = (right[row] - rhsSum) / diag
        }
        for (row in count - 1 downTo 0) {
            val rowBase = row * count
            val value = right[row] / matrix[rowBase + row]
            right[row] = value
            for (k in 0 until row) right[k] -= value * matrix[rowBase + k]
        }
    }
}
