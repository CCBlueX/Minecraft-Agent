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
import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.PI
import kotlin.math.abs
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
    private const val STEP_DEPTH = 3
    private const val CORNER_SIDE = 0.8
    private const val KNOCKBACK_CARRY = 5.0
    private const val SOLO_EDGE_REACH = 4.5
    private const val OUTNUMBERED_EDGE_REACH = 6.5
    private const val OUTNUMBERED_CARRY = 7.5
    private val EDGE_DISTANCES = doubleArrayOf(1.5, 2.5, 3.5)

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
        val perp = Vec3(-unit.z, 0.0, unit.x).scale(CORNER_SIDE)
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
        way == null || hasFloor(level, pos.add(way.scale(0.9)), STEP_DEPTH)

    fun guardEdges(fight: BuiltInFight, way: Vec3?) {
        val level = fight.body.level
        val player = fight.player
        val at = player.position()
        val velocity = player.deltaMovement.multiply(1.0, 0.0, 1.0)
        val activeWay = way ?: velocity.takeIf { it.lengthSqr() > 0.0025 }?.normalize()
        val edge = activeWay != null && !hasFloor(level, at.add(activeWay.scale(0.7)))
        fight.sneak = fight.sneak || edge || player.onGround() && !hasFloor(level, at)
        if (activeWay == null) return
        if (edge) {
            fight.forward = 0f
            fight.strafe = 0f
            fight.jump = false
            fight.sprint = false
            return
        }
        val side = Vec3(-activeWay.z, 0.0, activeWay.x).scale(0.6)
        val narrow = !hasFloor(level, at.add(side), VOID_DEPTH) || !hasFloor(level, at.subtract(side), VOID_DEPTH)
        if (narrow || EDGE_DISTANCES.any { !hasFloor(level, at.add(activeWay.scale(it)), VOID_DEPTH) }) {
            fight.jump = false
            fight.sprint = false
        }
    }

    fun canKnockOff(
        attacker: Vec3,
        here: Vec3,
        hasGround: (Vec3) -> Boolean,
        carry: Double = KNOCKBACK_CARRY,
    ): Boolean {
        val away = Vec3(here.x - attacker.x, 0.0, here.z - attacker.z)
        if (away.lengthSqr() < 1e-4) return false
        val unit = away.normalize()
        var step = 0.5
        while (step <= carry) {
            if (!hasGround(here.add(unit.scale(step)))) return true
            step += 0.5
        }
        return false
    }

    fun groundCentre(here: Vec3, hasGround: (Vec3) -> Boolean): Vec3? {
        var x = 0.0
        var z = 0.0
        var count = 0
        for (dx in -6..6) for (dz in -6..6) {
            val point = here.add(dx.toDouble(), 0.0, dz.toDouble())
            if (!hasGround(point)) continue
            x += point.x
            z += point.z
            count++
        }
        return if (count == 0) null else Vec3(x / count, here.y, z / count)
    }

    fun isSolid(level: Level, pos: BlockPos): Boolean =
        !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty

    /**
     * Strafe direction moving away from [flankers] so the primary target stays between the fighter and the crowd.
     *
     * @agent gemini-4-neon
     */
    fun herdStrafe(here: Vec3, yRot: Float, flankers: List<LivingEntity>): Int? {
        var awayX = 0.0
        var awayZ = 0.0
        for (flanker in flankers) {
            val dx = here.x - flanker.x
            val dz = here.z - flanker.z
            val dist = hypot(dx, dz).coerceAtLeast(0.5)
            val weight = 1.0 / dist
            awayX += dx / dist * weight
            awayZ += dz / dist * weight
        }
        val radians = yRot.toDouble() * (PI / 180.0)
        val leftDot = awayX * cos(radians) + awayZ * sin(radians)
        return when {
            abs(leftDot) < 0.1 -> null
            leftDot > 0.0 -> 1
            else -> -1
        }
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
     * Picks [wanted] strafe direction unless it approaches a void drop while the opposite side has solid ground.
     *
     * @agent gemini-4-neon
     */
    fun safeStrafeDir(level: Level, here: Vec3, yRot: Float, wanted: Int, buffer: Double): Int {
        val radians = yRot.toDouble() * (PI / 180.0)
        val side = Vec3(wanted * cos(radians), 0.0, wanted * sin(radians))
        if (hasFloorAlong(level, here, side, buffer)) return wanted
        val other = Vec3(-wanted * cos(radians), 0.0, -wanted * sin(radians))
        return if (hasFloorAlong(level, here, other, buffer)) -wanted else wanted
    }

    /**
     * Ground centre to retreat towards when [attacker] or any nearby flanker can knock the fighter into the void.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun cornerCentre(
        level: Level,
        here: Vec3,
        attacker: Vec3,
        distance: Double,
        flankers: List<LivingEntity>,
    ): Vec3? {
        val outnumbered = flankers.isNotEmpty()
        val reach = if (outnumbered) OUTNUMBERED_EDGE_REACH else SOLO_EDGE_REACH
        val carry = if (outnumbered) OUTNUMBERED_CARRY else KNOCKBACK_CARRY
        val hasFloor = { p: Vec3 -> hasFloor(level, p, VOID_DEPTH) }
        val byTarget = distance <= reach && canKnockOff(attacker, here, hasFloor, carry)
        val byFlanker = flankers.any {
            Aiming.horizontal(here, it.position()) <= reach && canKnockOff(it.position(), here, hasFloor, carry)
        }
        return if (byTarget || byFlanker) groundCentre(here, hasFloor) else null
    }

    /**
     * Whether any flanker within [range] stands behind the fighter's facing [head].
     *
     * @agent gemini-4-neon
     */
    fun isFlankedBehind(here: Vec3, head: Vec3, flankers: List<LivingEntity>, range: Double): Boolean =
        flankers.any { f ->
            Aiming.horizontal(here, f.position()) <= range &&
                Vec3(f.x - here.x, 0.0, f.z - here.z).dot(head) < 0.0
        }

    private fun isLava(level: Level, pos: BlockPos): Boolean =
        level.getFluidState(pos).type.isSame(Fluids.LAVA)
}
