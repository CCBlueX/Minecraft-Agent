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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.voidrescue.VoidSafety
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Fluids
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Edge, lava and void-gap checks that keep [Footwork] from stepping or getting knocked into hazards without blocking
 * movement across shallow terrain dips, stairs or one-block corner cutouts.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal object EdgeGuard {

    const val VOID_DEPTH: Int = VoidSafety.VOID_DEPTH.toInt()
    private const val GROUND_DEPTH = 4
    private const val KNOCKBACK_CARRY = 6.0
    private const val DIRECTIONS = 8

    fun hasFloor(level: Level, point: Vec3, depth: Int = GROUND_DEPTH): Boolean {
        val pos = BlockPos.containing(point)
        val limit = minOf(depth, maxOf(0, pos.y - level.minY))
        for (dy in 0..limit) {
            val below = pos.below(dy)
            if (isLava(level, below)) return false
            if (isSolid(level, below) || !level.getFluidState(below).isEmpty) return true
        }
        return false
    }

    fun hasVoidGap(level: Level, here: Vec3, goal: Vec3): Boolean {
        val way = goal.subtract(here).multiply(1.0, 0.0, 1.0)
        val length = way.length()
        if (length < 1.0) return false
        val unit = way.scale(1.0 / length)
        val perp = Vec3(-unit.z, 0.0, unit.x).scale(0.8)
        var step = 1.0
        while (step < length - 0.5) {
            val sample = here.add(unit.scale(step))
            val clear = !hasFloor(level, sample, VOID_DEPTH) &&
                !hasFloor(level, sample.add(perp), GROUND_DEPTH) &&
                !hasFloor(level, sample.subtract(perp), GROUND_DEPTH)
            if (clear) return true
            step += 1.0
        }
        return false
    }

    fun safeStep(level: Level, pos: Vec3, way: Vec3?): Boolean =
        way == null || hasFloor(level, pos.add(way.scale(0.9)), 3)

    /** @agent claude-opus-5-6 */
    fun canKnockOff(
        attacker: Vec3, here: Vec3, hasGround: (Vec3) -> Boolean, isWall: (Vec3) -> Boolean = { false },
        carry: Double = KNOCKBACK_CARRY,
    ): Boolean {
        val away = Vec3(here.x - attacker.x, 0.0, here.z - attacker.z)
        if (away.lengthSqr() < 1e-4) return false
        val unit = away.normalize()
        var step = 0.5
        while (step <= carry) {
            val probe = here.add(unit.scale(step))
            if (isWall(probe)) return false
            if (!hasGround(probe)) return true
            step += 0.5
        }
        return false
    }

    fun isWallAt(level: Level, point: Vec3): Boolean {
        val feet = BlockPos.containing(point)
        return isSolid(level, feet) && isSolid(level, feet.above())
    }

    fun isSolid(level: Level, pos: BlockPos): Boolean =
        !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty

    /**
     * Whether a one-block step-up stands ahead of [here] along horizontal unit vector [dir].
     *
     * @agent gemini-4-neon
     */
    fun hasStepUp(level: Level, here: Vec3, dir: Vec3): Boolean {
        val feet = BlockPos.containing(here.add(dir.scale(0.8)))
        return isSolid(level, feet) && !isSolid(level, feet.above()) && !isSolid(level, feet.above(2))
    }

    /**
     * Whether stepping [distance] blocks along [direction] from [here] stays over solid ground rather than a void drop.
     *
     * @agent gemini-4-neon
     */
    fun hasFloorAlong(level: Level, here: Vec3, direction: Vec3, distance: Double): Boolean {
        var step = 1.0
        while (step <= distance) {
            if (!hasFloor(level, here.add(direction.scale(step)), VOID_DEPTH)) return false
            step += 1.0
        }
        return true
    }

    /**
     * Distance up to [maxDistance] along [direction] from [here] before the first unblocked void drop.
     *
     * @agent gemini-4-neon
     */
    fun voidEdgeDistance(level: Level, here: Vec3, direction: Vec3, maxDistance: Double): Double =
        voidEdgeDistance(
            here = here,
            direction = direction,
            maxDistance = maxDistance,
            hasGround = { hasFloor(level, it, VOID_DEPTH) },
            isWall = { isWallAt(level, it) },
        )

    /** @agent gemini-4-neon */
    fun voidEdgeDistance(
        here: Vec3,
        direction: Vec3,
        maxDistance: Double,
        hasGround: (Vec3) -> Boolean,
        isWall: (Vec3) -> Boolean = { false },
    ): Double {
        var step = 0.5
        while (step <= maxDistance) {
            val probe = here.add(direction.scale(step))
            if (isWall(probe)) return maxDistance
            if (!hasGround(probe)) return step - 0.5
            step += 0.5
        }
        return maxDistance
    }

    /**
     * Shortest distance from [point] to an unblocked void drop across eight directions, capped at [maxDistance].
     *
     * @agent gemini-4-neon
     */
    fun nearestVoidDistance(level: Level, point: Vec3, maxDistance: Double): Double = nearestVoidDistance(
        point, maxDistance, { hasFloor(level, it, VOID_DEPTH) }, { isWallAt(level, it) },
    )

    fun nearestVoidDistance(
        point: Vec3, maxDistance: Double, hasGround: (Vec3) -> Boolean, isWall: (Vec3) -> Boolean = { false },
    ): Double {
        var nearest = maxDistance
        for (i in 0 until DIRECTIONS) {
            val angle = i * (2.0 * PI / DIRECTIONS)
            val dx = cos(angle); val dz = sin(angle)
            var step = 1.0
            while (step <= nearest) {
                val sample = point.add(dx * step, 0.0, dz * step)
                if (isWall(sample)) break
                if (!hasGround(sample)) {
                    nearest = minOf(nearest, step - 0.5)
                    break
                }
                step += 1.0
            }
        }
        return nearest
    }

    /**
     * Whether a sprint hit from [here] would knock [target] off a void edge.
     *
     * @agent gemini-4-neon
     */
    fun canKnockOffTarget(level: Level, here: Vec3, target: Vec3): Boolean =
        canKnockOff(here, target, { hasFloor(level, it, VOID_DEPTH) }, { isWallAt(level, it) }, 4.5)

    private fun isLava(level: Level, pos: BlockPos): Boolean =
        level.getFluidState(pos).type.isSame(Fluids.LAVA)
}
