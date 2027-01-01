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

package net.ccbluex.agent.skills.maps

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.entity.Player
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos

/**
 * One glide through open space, as down a cave, flown by the navigator: along the [course] it knows, else far
 * along the most open way, picked anew as the cave turns; once the map says it is safe to land, or the way ends,
 * down onto the nearest ground ahead.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
internal class Glide(private val changes: Changes) {

    /**
     * The points flown, every [POINT_TICKS] ticks.
     */
    val points = ArrayList<KnownMap.Point>()

    var ticks = 0
        private set

    /**
     * Where the glide lands, once it does; touches near it are the touch-down.
     */
    var landing: Vec3? = null
        private set

    private var courseIndex = 0

    /**
     * Glides until the player is on the ground or dead. A goal stays until the player comes near it or the way
     * turns away from it, as every new one is a new route for the navigator.
     *
     * @agent gemini-4-neon
     */
    suspend fun fly(agent: Agent, course: KnownMap.Course?) {
        val player = agent.body.player
        var goal: Vec3? = null
        var heading = player.deltaMovement.horizontal().takeIf { it.lengthSqr() > 1e-4 }?.normalize()
            ?: player.lookAngle.horizontal().takeIf { it.lengthSqr() > 1e-4 }?.normalize()
            ?: ViewRotation(player.yRot, 0f).viewVector
        while (player.isAlive && player.isFallFlying) {
            if (ticks % POINT_TICKS == 0) points += KnownMap.Point.of(player.position())
            val landHere = landing == null &&
                changes.recentChat(LAND_TICKS).any { LAND.containsMatchIn(it.lowercase(Locale.ROOT)) }
            if (landHere || landing == null && ticks % GOAL_TICKS == 0) {
                val updated = stepGoal(agent, player, course, heading, goal, landHere)
                goal = updated.first
                heading = updated.second
            }
            ticks++
            waitTicks(1)
        }
        points += KnownMap.Point.of(player.position())
    }

    private fun stepGoal(
        agent: Agent,
        player: Player,
        course: KnownMap.Course?,
        heading: Vec3,
        goal: Vec3?,
        landHere: Boolean,
    ): Pair<Vec3?, Vec3> {
        val position = player.position()
        val next = when {
            landHere -> ground(player, heading)?.also { landing = it }
            course != null -> ahead(course, position)
            else -> openWay(player, heading)
        }?.let { if (it == landing) it else aloft(player, it) } ?: return goal to heading
        val due = goal == null || next == landing || goal.distanceTo(position) < NEAR_GOAL ||
            angle(next.subtract(position), goal.subtract(position)) > TURNED
        if (!due) return goal to heading
        val nextHeading = next.subtract(position).horizontal().takeIf { it.lengthSqr() > 1e-4 }?.normalize()
            ?: heading
        agent.navigator.moveTo(next, if (next == landing) LANDING_RADIUS else PASS_RADIUS)
        return next to nextHeading
    }

    /**
     * The course point [AHEAD] blocks past the one nearest [position], advancing monotonically through a forward
     * window so looping courses do not jump laps; falls back to the global nearest if drifted far off-course.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    internal fun ahead(course: KnownMap.Course, position: Vec3): Vec3? {
        val points = course.points.map { it.toVec3() }
        if (points.isEmpty()) return null
        val start = courseIndex.coerceIn(0, points.lastIndex)
        val end = minOf(points.lastIndex, start + COURSE_WINDOW)
        val windowNearest = (start..end).minBy { points[it].distanceTo(position) }
        val nearest = if (points[windowNearest].distanceTo(position) <= COURSE_DRIFT) {
            windowNearest
        } else {
            points.indices.minBy { points[it].distanceTo(position) }
        }
        courseIndex = nearest
        var travelled = 0.0
        for (i in nearest + 1 until points.size) {
            travelled += points[i].distanceTo(points[i - 1])
            if (travelled >= AHEAD) return points[i]
        }
        return course.end.toVec3().also { landing = it }
    }

    /**
     * [goal] lifted off any floor right below it: the navigator lands on a goal with ground, and the map's course
     * kills a player landing before its end.
     */
    private fun aloft(player: Player, goal: Vec3): Vec3 {
        val level = player.level()
        val below = BlockPos.containing(goal).below()
        return if (level.getBlockState(below).getCollisionShape(level, below).isEmpty) {
            goal
        } else {
            goal.add(0.0, LIFT, 0.0)
        }
    }

    /**
     * @agent gemini-4-neon
     */
    private fun angle(a: Vec3, b: Vec3): Double {
        val lengths = a.length() * b.length()
        return if (lengths < 1e-6) 0.0 else acos((a.dot(b) / lengths).coerceIn(-1.0, 1.0)) * 180.0 / PI
    }

    /**
     * A point far along the most open way from the player, not turning back on [heading]: down a shaft at first,
     * along the cave after, preferring tunnel centers over wall-grazing rays via neighbor clearance.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    internal fun openWay(player: Player, heading: Vec3): Vec3 {
        val eye = player.eyePosition
        val yaw = ViewRotation.fromVector(heading).yRot
        val clearances = Array(YAWS.size) { yi ->
            DoubleArray(PITCHES.size) { pi ->
                val direction = ViewRotation(yaw + YAWS[yi], PITCHES[pi].toFloat()).viewVector
                rayClearance(player, eye, direction, SIGHT)
            }
        }
        return bestOpenTarget(player, eye, yaw, heading, clearances)
    }

    private fun rayClearance(player: Player, eye: Vec3, direction: Vec3, distance: Double): Double {
        val context = ClipContext(
            eye,
            eye.add(direction.scale(distance)),
            ClipContext.Block.COLLIDER,
            player,
            ClipContext.Fluid.ANY,
        )
        val hit = player.level().clip(context)
        return if (hit.type == HitResult.Type.MISS) distance else hit.location.distanceTo(eye)
    }

    private fun bestOpenTarget(
        player: Player,
        eye: Vec3,
        yaw: Float,
        heading: Vec3,
        clearances: Array<DoubleArray>,
    ): Vec3 {
        var bestDirection = heading
        var bestFree = SIGHT
        var bestXRot = 0
        var bestScore = Double.NEGATIVE_INFINITY
        for (yi in YAWS.indices) {
            val prevY = (yi - 1).coerceAtLeast(0)
            val nextY = (yi + 1).coerceAtMost(YAWS.lastIndex)
            val dYaw = YAWS[yi]
            for (pi in PITCHES.indices) {
                val free = clearances[yi][pi]
                val sideMargin = minOf(clearances[prevY][pi], clearances[nextY][pi])
                val xRot = PITCHES[pi]
                val pitchCost = if (xRot < 0) UP_COST else 0.0
                val score = free + sideMargin * CENTER_WEIGHT - abs(dYaw) * TURN_COST - pitchCost
                if (score > bestScore) {
                    bestScore = score
                    bestDirection = ViewRotation(yaw + dYaw, xRot.toFloat()).viewVector
                    bestFree = free
                    bestXRot = xRot
                }
            }
        }
        val reach = if (bestXRot >= STEEP) {
            (bestFree - FLOOR_GAP).coerceAtLeast(MIN_FREE)
        } else {
            bestFree.coerceAtLeast(MIN_FREE) * FAR
        }
        val raw = eye.add(bestDirection.scale(reach))
        return if (bestXRot >= STEEP) raw else centerTarget(player, eye, bestDirection, bestFree, raw)
    }

    private fun centerTarget(player: Player, eye: Vec3, direction: Vec3, free: Double, raw: Vec3): Vec3 {
        val horizontal = direction.horizontal()
        if (horizontal.lengthSqr() < 1e-4) return raw
        val forward = horizontal.normalize()
        val left = Vec3(forward.z, 0.0, -forward.x)
        val probe = eye.add(direction.scale((free * 0.5).coerceIn(CENTER_PROBE_MIN, CENTER_PROBE_MAX)))
        val leftSpace = rayClearance(player, probe, left, CENTER_PROBE)
        val rightSpace = rayClearance(player, probe, left.scale(-1.0), CENTER_PROBE)
        val shift = ((leftSpace - rightSpace) * 0.5).coerceIn(-CENTER_SHIFT, CENTER_SHIFT)
        return raw.add(left.scale(shift))
    }

    /**
     * The nearest standing place ahead along [heading], [MIN_LAND] to [SIGHT] blocks off, at most [DROP] below.
     */
    private fun ground(player: Player, heading: Vec3): Vec3? {
        val level = player.level()
        val from = player.position()
        var distance = MIN_LAND
        while (distance <= SIGHT) {
            val column = from.add(heading.scale(distance))
            for (dy in 0..DROP.toInt()) {
                val feet = BlockPos.containing(column.x, from.y - dy, column.z)
                val below = feet.below()
                val belowState = level.getBlockState(below)
                if (!belowState.isAir && level.getBlockState(feet).isAir && level.getBlockState(feet.above()).isAir &&
                    belowState.isFaceSturdy(level, below, Direction.UP)
                ) {
                    return Vec3.atBottomCenterOf(feet)
                }
            }
            distance += 1.0
        }
        return null
    }

    private companion object {
        const val POINT_TICKS = 10
        const val GOAL_TICKS = 10
        const val SIGHT = 96.0
        const val MIN_FREE = 8.0
        const val FAR = 4.0
        const val STEEP = 50
        const val FLOOR_GAP = 6.0
        const val AHEAD = 120.0
        const val NEAR_GOAL = 48.0
        const val TURNED = 35.0
        const val LIFT = 3.0
        const val LAND_TICKS = 100
        const val MIN_LAND = 6.0
        const val DROP = 40.0
        const val PASS_RADIUS = 4.0
        const val LANDING_RADIUS = 1.0
        const val YAW_STEP = 15
        const val MIN_X_ROT = -10
        const val MAX_X_ROT = 80
        const val X_ROT_STEP = 10
        val YAWS = (-135..135 step YAW_STEP).toList()
        val PITCHES = (MIN_X_ROT..MAX_X_ROT step X_ROT_STEP).toList()
        const val TURN_COST = 0.2
        const val UP_COST = 4.0
        const val CENTER_WEIGHT = 0.35
        const val CENTER_PROBE = 8.0
        const val CENTER_PROBE_MIN = 4.0
        const val CENTER_PROBE_MAX = 24.0
        const val CENTER_SHIFT = 4.0
        const val COURSE_WINDOW = 8
        const val COURSE_DRIFT = 40.0
        val LAND = Regex("""safe to land|landing gear|land now""")
    }
}
