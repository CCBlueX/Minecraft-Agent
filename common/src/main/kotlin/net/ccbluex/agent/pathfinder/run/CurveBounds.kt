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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.run.Dual.Force
import net.ccbluex.agent.pathfinder.run.Dual.Half
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.block.Blocks
import kotlin.math.abs

/**
 * Separates obstacle, floor-support and ceiling half-space constraints around a [BeatPlan] for [CurveFit] and [Dual].
 *
 * @agent gemini-4-neon
 */
internal class CurveBounds(private val course: Course) {

    val halves = ArrayList<Half>(MAX_HALVES)
    val forces = ArrayList<Force>(MAX_HALVES)

    fun clear() {
        halves.clear()
        forces.clear()
    }

    fun seedSupports(bp: BeatPlan) {
        val reach = PlayerMotion.HALF_WIDTH - MARGIN
        for (k in 1 until bp.ticks) {
            if (!bp.isGround(k + 1) || bp.isGround(k) || bp.beatY[k + 1] > bp.beatY[k] + 0.01) continue
            val gx = bp.guideX[k]
            val gz = bp.guideZ[k]
            val rect = findSupportRect(gx, bp.beatY[k + 1], gz) ?: continue
            val x0 = rect[0] - reach
            val x1 = rect[1] + reach
            val z0 = rect[2] - reach
            val z1 = rect[3] + reach
            if (gx - x0 < NARROW_SEED) addHalf(k, 0, -1.0, -x0)
            if (x1 - gx < NARROW_SEED) addHalf(k, 0, 1.0, x1)
            if (gz - z0 < NARROW_SEED) addHalf(k, 1, -1.0, -z0)
            if (z1 - gz < NARROW_SEED) addHalf(k, 1, 1.0, z1)
        }
    }

    fun pruneInactive(curve: Dual.Curve, last: Int) {
        var w = 0
        for (i in halves.indices) {
            val h = halves[i]
            val f = forces[i]
            if (h.at == last || f.weight > 0.01 || h.slack(curve.px[h.at], curve.pz[h.at]) < 0.05) {
                halves[w] = h
                forces[w] = f
                w++
            }
        }
        while (halves.size > w) {
            halves.removeAt(halves.lastIndex)
            forces.removeAt(forces.lastIndex)
        }
    }

    fun addViolations(bp: BeatPlan, curve: Dual.Curve, margin: Double): Int {
        var added = 0
        for (k in 0 until bp.ticks) {
            val t = k + 1
            val px = curve.px[t]
            val pz = curve.pz[t]
            val y = bp.beatY[t]
            val lowY = minOf(bp.beatY[k], y)
            val highY = maxOf(bp.beatY[k], y)
            added += checkObstacles(
                bp = bp, t = t, px = px, pz = pz, lowY = lowY, highY = highY, margin = margin,
            )
            val xFirst = abs(px - curve.px[k]) >= abs(pz - curve.pz[k])
            val cx = if (xFirst) px else curve.px[k]
            val cz = if (xFirst) curve.pz[k] else pz
            added += checkObstacles(bp = bp, t = t, px = cx, pz = cz, lowY = y, highY = y, margin = margin)
            added += checkBeatSurface(bp, curve, k, margin)
        }
        return added
    }

    private fun checkBeatSurface(bp: BeatPlan, curve: Dual.Curve, k: Int, margin: Double): Int {
        val t = k + 1
        val y = bp.beatY[t]
        var added = 0
        if (bp.isGround(t)) {
            if (y <= bp.beatY[k] + 0.01) {
                if (k > 0) {
                    added += checkSupport(bp = bp, t = k, px = curve.px[k], y = y, pz = curve.pz[k], margin = margin)
                }
            } else {
                added += checkSupport(bp = bp, t = t, px = curve.px[t], y = y, pz = curve.pz[t], margin = margin)
            }
        }
        if (bp.isCeiling(t) && k > 0) {
            added += checkCeiling(bp = bp, t = k, px = curve.px[k], y = y, pz = curve.pz[k], margin = margin)
        }
        return added
    }

    fun checkObstacles(
        bp: BeatPlan,
        t: Int,
        px: Double,
        pz: Double,
        lowY: Double,
        highY: Double,
        margin: Double,
    ): Int {
        val r = PlayerMotion.HALF_WIDTH + margin
        val minY = lowY + BODY_INSET
        val maxY = highY + PlayerMotion.HEIGHT - BODY_INSET
        val probe = ObstacleProbe(
            t = t, px = px, pz = pz, gx = bp.guideX[t], gz = bp.guideZ[t], yMin = minY, yMax = maxY,
        )
        var added = 0
        for (bx in Mth.floor(px - r)..Mth.floor(px + r)) {
            for (bz in Mth.floor(pz - r)..Mth.floor(pz + r)) {
                for (by in Mth.floor(minY)..Mth.floor(maxY)) {
                    added += checkCell(probe = probe, bx = bx, by = by, bz = bz, r = r)
                }
            }
        }
        return added
    }

    private class ObstacleProbe(
        val t: Int,
        val px: Double,
        val pz: Double,
        val gx: Double,
        val gz: Double,
        val yMin: Double,
        val yMax: Double,
    )

    private fun checkCell(probe: ObstacleProbe, bx: Int, by: Int, bz: Int, r: Double): Int {
        val terrain = course.terrain
        val state = terrain.state(bx, by, bz)
        val hazard = Terrain.isHazard(state) && state.block !== Blocks.MAGMA_BLOCK
        if (hazard || !terrain.isKnown(bx, by, bz)) {
            return avoidRect(probe, doubleArrayOf(bx - r, bx + 1.0 + r, bz - r, bz + 1.0 + r))
        }
        val shape = state.getCollisionShape(terrain.level, BlockPos(bx, by, bz))
        if (shape.isEmpty) return 0
        var added = 0
        for (box in shape.toAabbs()) {
            if (by + box.maxY <= probe.yMin || by + box.minY >= probe.yMax) continue
            val rect = doubleArrayOf(bx + box.minX - r, bx + box.maxX + r, bz + box.minZ - r, bz + box.maxZ + r)
            added += avoidRect(probe, rect)
        }
        return added
    }

    private fun avoidRect(p: ObstacleProbe, rect: DoubleArray): Int {
        val minX = rect[0]
        val maxX = rect[1]
        val minZ = rect[2]
        val maxZ = rect[3]
        if (p.px <= minX || p.px >= maxX || p.pz <= minZ || p.pz >= maxZ) return 0
        val s0 = minX - p.gx
        val s1 = p.gx - maxX
        val s2 = minZ - p.gz
        val s3 = p.gz - maxZ
        var bestSide = 0
        var bestSlack = s0
        if (s1 > bestSlack) {
            bestSlack = s1
            bestSide = 1
        }
        if (s2 > bestSlack) {
            bestSlack = s2
            bestSide = 2
        }
        if (s3 > bestSlack) bestSide = 3
        return when (bestSide) {
            0 -> addHalf(p.t, 0, 1.0, minX)
            1 -> addHalf(p.t, 0, -1.0, -maxX)
            2 -> addHalf(p.t, 1, 1.0, minZ)
            else -> addHalf(p.t, 1, -1.0, -maxZ)
        }
    }

    fun checkSupport(bp: BeatPlan, t: Int, px: Double, y: Double, pz: Double, margin: Double): Int {
        val reach = PlayerMotion.HALF_WIDTH - margin
        if (hasSurfaceAt(x = px, y = y, z = pz, reach = reach, isCeiling = false)) return 0
        val rect = findSupportRect(bp.guideX[t], y, bp.guideZ[t]) ?: return 0
        return clampToRect(t, px, pz, doubleArrayOf(rect[0] - reach, rect[1] + reach, rect[2] - reach, rect[3] + reach))
    }

    private fun checkCeiling(bp: BeatPlan, t: Int, px: Double, y: Double, pz: Double, margin: Double): Int {
        val reach = PlayerMotion.HALF_WIDTH - margin
        if (hasSurfaceAt(x = px, y = y + PlayerMotion.HEIGHT, z = pz, reach = reach, isCeiling = true)) return 0
        val bx = Mth.floor(bp.guideX[t]).toDouble()
        val bz = Mth.floor(bp.guideZ[t]).toDouble()
        return clampToRect(t, px, pz, doubleArrayOf(bx - reach, bx + 1.0 + reach, bz - reach, bz + 1.0 + reach))
    }

    private fun clampToRect(t: Int, px: Double, pz: Double, rect: DoubleArray): Int {
        var added = 0
        if (px < rect[0]) added += addHalf(t, 0, -1.0, -rect[0])
        if (px > rect[1]) added += addHalf(t, 0, 1.0, rect[1])
        if (pz < rect[2]) added += addHalf(t, 1, -1.0, -rect[2])
        if (pz > rect[3]) added += addHalf(t, 1, 1.0, rect[3])
        return added
    }

    private class SurfaceProbe(
        val x: Double,
        val y: Double,
        val z: Double,
        val reach: Double,
        val isCeiling: Boolean,
    ) {
        val tol: Double = if (isCeiling) 0.03 else 0.02
    }

    private fun hasSurfaceAt(x: Double, y: Double, z: Double, reach: Double, isCeiling: Boolean): Boolean {
        val by = Mth.floor(if (isCeiling) y + 0.01 else y - 0.01)
        val probe = SurfaceProbe(x = x, y = y, z = z, reach = reach, isCeiling = isCeiling)
        for (bx in Mth.floor(x - reach)..Mth.floor(x + reach)) {
            for (bz in Mth.floor(z - reach)..Mth.floor(z + reach)) {
                if (cellHasSurface(bx, by, bz, probe)) return true
            }
        }
        return false
    }

    private fun cellHasSurface(bx: Int, by: Int, bz: Int, probe: SurfaceProbe): Boolean {
        val terrain = course.terrain
        val shape = terrain.state(bx, by, bz).getCollisionShape(terrain.level, BlockPos(bx, by, bz))
        if (shape.isEmpty) return false
        return shape.toAabbs().any { box ->
            val face = by + if (probe.isCeiling) box.minY else box.maxY
            abs(face - probe.y) < probe.tol &&
                bx + box.minX <= probe.x + probe.reach && bx + box.maxX >= probe.x - probe.reach &&
                bz + box.minZ <= probe.z + probe.reach && bz + box.maxZ >= probe.z - probe.reach
        }
    }

    private fun findSupportRect(gx: Double, y: Double, gz: Double): DoubleArray? {
        val by = Mth.floor(y - 0.01)
        var best: DoubleArray? = null
        var bestBx = 0
        var bestBz = 0
        var bestDist = Double.MAX_VALUE
        for (bx in Mth.floor(gx - 0.35)..Mth.floor(gx + 0.35)) {
            for (bz in Mth.floor(gz - 0.35)..Mth.floor(gz + 0.35)) {
                val cand = bestSupportBox(bx = bx, by = by, bz = bz, gx = gx, y = y, gz = gz) ?: continue
                if (cand[4] < bestDist) {
                    bestDist = cand[4]
                    bestBx = bx
                    bestBz = bz
                    best = cand
                }
            }
        }
        val rect = best ?: return null
        if (rect[1] - rect[0] >= 0.99 && rect[3] - rect[2] >= 0.99) {
            expandFullSupport(bx = bestBx, by = by, bz = bestBz, y = y, rect = rect)
        }
        return rect
    }

    private fun bestSupportBox(bx: Int, by: Int, bz: Int, gx: Double, y: Double, gz: Double): DoubleArray? {
        val terrain = course.terrain
        val shape = terrain.state(bx, by, bz).getCollisionShape(terrain.level, BlockPos(bx, by, bz))
        if (shape.isEmpty) return null
        var best: DoubleArray? = null
        var bestDist = Double.MAX_VALUE
        for (box in shape.toAabbs()) {
            if (abs(by + box.maxY - y) >= 0.02) continue
            val d = Mth.lengthSquared(bx + (box.minX + box.maxX) * 0.5 - gx, bz + (box.minZ + box.maxZ) * 0.5 - gz)
            if (d < bestDist) {
                bestDist = d
                best = doubleArrayOf(bx + box.minX, bx + box.maxX, bz + box.minZ, bz + box.maxZ, d)
            }
        }
        return best
    }

    private fun expandFullSupport(bx: Int, by: Int, bz: Int, y: Double, rect: DoubleArray) {
        var x0 = bx
        var x1 = bx
        var z0 = bz
        var z1 = bz
        repeat(2) {
            if ((z0..z1).all { isFullTop(x0 - 1, by, it, y) }) x0--
            if ((z0..z1).all { isFullTop(x1 + 1, by, it, y) }) x1++
            if ((x0..x1).all { isFullTop(it, by, z0 - 1, y) }) z0--
            if ((x0..x1).all { isFullTop(it, by, z1 + 1, y) }) z1++
        }
        rect[0] = x0.toDouble()
        rect[1] = x1 + 1.0
        rect[2] = z0.toDouble()
        rect[3] = z1 + 1.0
    }

    private fun isFullTop(x: Int, by: Int, z: Int, y: Double): Boolean {
        val s = course.terrain.state(x, by, z)
        return !Terrain.isHazard(s) && s.isCollisionShapeFullBlock(course.terrain.level, BlockPos(x, by, z)) &&
            abs(by + 1.0 - y) < 0.02
    }

    fun addHalf(at: Int, axis: Int, sign: Double, bound: Double): Int {
        if (halves.size >= MAX_HALVES) return 0
        for (i in halves.indices) {
            val h = halves[i]
            if (h.at == at && h.axis == axis && h.sign == sign && h.bound <= bound + 1.0E-4) return 0
        }
        halves.add(Half(at = at, axis = axis, sign = sign, bound = bound))
        forces.add(Force(0.1))
        return 1
    }

    companion object {
        const val MARGIN = 0.005
        const val MAX_HALVES = 72
        private const val NARROW_SEED = 0.5
        private const val BODY_INSET = 0.02
    }
}
