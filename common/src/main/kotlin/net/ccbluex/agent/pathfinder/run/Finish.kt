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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.block.Fluids
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Finish geometry for a [Course], supporting both [NearDestination] and 3D [BoxDestination] volumes with uniform goal
 * checks, edge headings, outer-zone entry ticks and distance queries.
 *
 * @agent gemini-4-neon
 */
internal class Finish private constructor(
    private val goal: Vec3,
    private val outer: AABB,
    private val edge: AABB,
    private val box: AABB?,
    private val goalRadiusSqr: Double,
    private val innerGoalRadiusSqr: Double,
) {

    val goalX: Double get() = goal.x
    val goalZ: Double get() = goal.z
    val outerMinX: Double get() = outer.minX
    val outerMaxX: Double get() = outer.maxX
    val outerMinZ: Double get() = outer.minZ
    val outerMaxZ: Double get() = outer.maxZ

    fun isOuterGoalY(y: Double): Boolean = if (box != null) {
        y + PlayerMotion.HEIGHT > box.minY && y < box.maxY
    } else {
        y >= outer.minY && y <= outer.maxY
    }

    fun isInOuterGoal(x: Double, y: Double, z: Double): Boolean = if (box != null) {
        x > outer.minX && x < outer.maxX && y + PlayerMotion.HEIGHT > box.minY && y < box.maxY &&
            z > outer.minZ && z < outer.maxZ
    } else {
        x > outer.minX && x < outer.maxX && z > outer.minZ && z < outer.maxZ && y >= outer.minY && y <= outer.maxY
    }

    fun isAtGoal(motion: PlayerMotion): Boolean {
        if (box != null) return isInOuterGoal(motion.x, motion.y, motion.z)
        val dx = motion.x - goal.x
        val dz = motion.z - goal.z
        val horizSqr = dx * dx + dz * dz
        if (horizSqr >= innerGoalRadiusSqr) return false
        val dy = motion.y - goal.y
        return horizSqr + dy * dy < goalRadiusSqr
    }

    fun goalHeading(motion: PlayerMotion): Float =
        (atan2(-(goal.x - motion.x), goal.z - motion.z) * Mth.RAD_TO_DEG).toFloat()

    fun goalEdgeHeading(motion: PlayerMotion): Float {
        val tx = motion.x.coerceIn(edge.minX, edge.maxX)
        val tz = motion.z.coerceIn(edge.minZ, edge.maxZ)
        val dx = tx - motion.x
        val dz = tz - motion.z
        if (dx * dx + dz * dz < 0.04) return goalHeading(motion)
        return (atan2(-dx, dz) * Mth.RAD_TO_DEG).toFloat()
    }

    fun goalDistanceSqr(motion: PlayerMotion): Double {
        val dx = motion.x - goal.x
        val dy = motion.y - goal.y
        val dz = motion.z - goal.z
        return dx * dx + dy * dy + dz * dz
    }

    fun goalLeft(motion: PlayerMotion): Float {
        val tx = motion.x.coerceIn(edge.minX, edge.maxX)
        val tz = motion.z.coerceIn(edge.minZ, edge.maxZ)
        val dx = tx - motion.x
        val dz = tz - motion.z
        val dist = sqrt(dx * dx + dz * dz)
        val toward = if (dist > 1.0E-4) (motion.deltaX * dx + motion.deltaZ * dz) / dist else 0.0
        return ((dist - toward * Lane.SPEED_WORTH) * Field.PACE).toFloat()
    }

    fun outerGoalDistance(x: Double, y: Double, z: Double): Double {
        val ex = maxOf(0.0, maxOf(outer.minX - x, x - outer.maxX))
        val ez = maxOf(0.0, maxOf(outer.minZ - z, z - outer.maxZ))
        val ey = when {
            y < outer.minY -> outer.minY - y
            y > outer.maxY -> y - outer.maxY
            else -> 0.0
        }
        return sqrt(ex * ex + ey * ey + ez * ez)
    }

    fun outerEntryTick(run: Run): Int {
        val ticks = run.ticks
        for (i in ticks.indices) {
            val p = ticks[i].position
            if (isInOuterGoal(p.x, p.y, p.z)) return i + 1
        }
        return ticks.size
    }

    companion object {
        private const val INNER_GOAL_RADIUS = 0.52
        private const val MAX_INNER_GOAL_DY = 1.5

        fun of(terrain: Terrain, destination: Destination, canSwim: Boolean): Finish = when (destination) {
            is BoxDestination -> ofBox(destination.box)
            is NearDestination -> ofNear(terrain, destination, canSwim)
            else -> ofNear(terrain, NearDestination(destination.ends.first(), 0.75), canSwim)
        }

        private fun ofBox(box: AABB): Finish {
            val hw = PlayerMotion.HALF_WIDTH
            return Finish(
                goal = box.center,
                outer = AABB(
                    minX = box.minX - hw, minY = box.minY - PlayerMotion.HEIGHT, minZ = box.minZ - hw,
                    maxX = box.maxX + hw, maxY = box.maxY, maxZ = box.maxZ + hw,
                ),
                edge = box,
                box = box,
                goalRadiusSqr = 0.0,
                innerGoalRadiusSqr = 0.0,
            )
        }

        private fun ofNear(terrain: Terrain, goal: NearDestination, canSwim: Boolean): Finish {
            val c = goal.center
            val r = goal.radius
            val reach = r + PlayerMotion.HALF_WIDTH
            return Finish(
                goal = c,
                outer = AABB(
                    minX = c.x - reach, minY = c.y - r, minZ = c.z - reach,
                    maxX = c.x + reach, maxY = c.y + r + PlayerMotion.HEIGHT, maxZ = c.z + reach,
                ),
                edge = AABB(
                    minX = c.x - r, minY = c.y - r, minZ = c.z - r,
                    maxX = c.x + r, maxY = c.y + r, maxZ = c.z + r,
                ),
                box = null,
                goalRadiusSqr = r * r,
                innerGoalRadiusSqr = computeInnerGoalRadiusSqr(terrain, c, r, canSwim),
            )
        }

        private fun computeInnerGoalRadiusSqr(terrain: Terrain, c: Vec3, radius: Double, canSwim: Boolean): Double {
            if (radius <= INNER_GOAL_RADIUS) return radius * radius
            val gx = Mth.floor(c.x)
            val gy = Mth.floor(c.y)
            val gz = Mth.floor(c.z)
            val top = (0..2).firstNotNullOfOrNull { d -> terrain.standHeight(gx, gy - d, gz).takeIf { !it.isNaN() } }
                ?: return radius * radius
            if (abs(top - c.y) > minOf(radius, MAX_INNER_GOAL_DY)) return radius * radius
            val clear = terrain.isClear(terrain.box(c.x, top, c.z)) && terrain.isSupported(Vec3(c.x, top, c.z))
            val fluid = terrain.state(gx, Mth.floor(top), gz).fluidState
            val safe = clear && (fluid.isEmpty || (canSwim && fluid.type.isSame(Fluids.WATER))) &&
                !terrain.isHazard(gx, gy, gz)
            return if (safe) INNER_GOAL_RADIUS * INNER_GOAL_RADIUS else radius * radius
        }

        fun goalSpots(destination: Destination, spots: Spots, centerX: Double, centerZ: Double): List<Spot> =
            when (destination) {
                is NearDestination -> {
                    val radius = ceil(destination.radius)
                    val lo = BlockPos.containing(destination.center.add(-radius, -radius, -radius))
                    val hi = BlockPos.containing(destination.center.add(radius, radius, radius))
                    BlockPos.betweenClosed(lo, hi).asSequence()
                        .filter(destination::isGoal).mapNotNull { spots.at(it.x, it.y, it.z) }.toList()
                }
                is BoxDestination -> boxGoalSpots(destination, spots, centerX, centerZ)
                else -> destination.ends.mapNotNull { spots.around(Mth.floor(it.x), Mth.floor(it.y), Mth.floor(it.z)) }
            }

        private fun boxGoalSpots(goal: BoxDestination, spots: Spots, centerX: Double, centerZ: Double): List<Spot> {
            val b = goal.box
            val lo = BlockPos(
                Mth.floor(b.minX - 1.0), Mth.floor(b.minY - PlayerMotion.HEIGHT - 1.0), Mth.floor(b.minZ - 1.0),
            )
            val hi = BlockPos(Mth.floor(b.maxX + 1.0), Mth.floor(b.maxY + 1.0), Mth.floor(b.maxZ + 1.0))
            val direct = BlockPos.betweenClosed(lo, hi).asSequence()
                .filter(goal::isGoal).mapNotNull { spots.at(it.x, it.y, it.z) }.toList()
            if (direct.isNotEmpty()) return direct
            return BlockPos.betweenClosed(lo.offset(-2, -2, -2), hi.offset(2, 2, 2)).asSequence()
                .mapNotNull { spots.at(it.x, it.y, it.z) }
                .sortedBy { Mth.lengthSquared(it.centerX - centerX, it.centerZ - centerZ) }
                .take(6).toList()
        }

        fun outerEntryTick(run: Run, destination: Destination): Int = when (destination) {
            is BoxDestination -> ofBox(destination.box).outerEntryTick(run)
            is NearDestination -> outerEntryTick(run, destination.center, destination.radius)
            else -> run.ticks.size
        }

        fun outerEntryTick(run: Run, center: Vec3, radius: Double): Int {
            val reach = radius + PlayerMotion.HALF_WIDTH
            val ticks = run.ticks
            for (i in ticks.indices) {
                val p = ticks[i].position
                val dy = p.y - center.y
                if (abs(p.x - center.x) < reach && abs(p.z - center.z) < reach &&
                    dy >= -radius && dy <= radius + PlayerMotion.HEIGHT
                ) {
                    return i + 1
                }
            }
            return ticks.size
        }
    }
}
