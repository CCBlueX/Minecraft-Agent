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
    private const val KNOCKBACK_CARRY = 6.0
    private const val INLAND_SCAN = 10.0
    private const val INLAND_DIRS = 8
    private val EDGE_DISTANCES = doubleArrayOf(1.5, 2.5)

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
            val inland = inlandDirection(level, at)
            if (inland != null && hasFloor(level, at.add(inland.scale(0.7)))) {
                val safeRun = hasFloor(level, at) && hasFloorAlong(level, at, inland, 2.5)
                fight.footwork.stepTowardsDirection(inland, weave = false)
                fight.jump = false
                fight.sneak = !safeRun
                fight.sprint = safeRun && fight.forward > 0f
            } else {
                fight.forward = 0f
                fight.strafe = 0f
                fight.jump = false
                fight.sprint = false
            }
            return
        }
        val side = Vec3(-activeWay.z, 0.0, activeWay.x).scale(0.6)
        val narrow = !hasFloor(level, at.add(side), VOID_DEPTH) && !hasFloor(level, at.subtract(side), VOID_DEPTH)
        val aheadDrop = EDGE_DISTANCES.any { !hasFloor(level, at.add(activeWay.scale(it)), VOID_DEPTH) }
        if (narrow || aheadDrop) fight.jump = false
        if (aheadDrop) fight.sprint = false
    }

    fun canKnockOff(
        attacker: Vec3, here: Vec3, hasGround: (Vec3) -> Boolean, carry: Double = KNOCKBACK_CARRY,
    ): Boolean = canKnockOff(attacker, here, hasGround, { false }, carry)

    fun canKnockOff(
        attacker: Vec3, here: Vec3, hasGround: (Vec3) -> Boolean, isWall: (Vec3) -> Boolean,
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
     * Whether a one-block step-up stands ahead of [here] along horizontal unit vector [dir].
     *
     * @agent gemini-4-neon
     */
    fun hasStepUp(level: Level, here: Vec3, dir: Vec3): Boolean {
        val feet = BlockPos.containing(here.add(dir.scale(0.8)))
        return isSolid(level, feet) && !isSolid(level, feet.above()) && !isSolid(level, feet.above(2))
    }

    /**
     * Strafe direction moving away from [flankers] so the primary target stays between the fighter and the crowd.
     *
     * @agent gemini-4-neon
     */
    fun herdStrafe(here: Vec3, yRot: Float, flankers: List<LivingEntity>): Int? {
        var awayX = 0.0; var awayZ = 0.0
        for (flanker in flankers) {
            val dx = here.x - flanker.x; val dz = here.z - flanker.z
            val dist = hypot(dx, dz).coerceAtLeast(0.5)
            awayX += dx / (dist * dist); awayZ += dz / (dist * dist)
        }
        val radians = yRot.toDouble() * (PI / 180.0)
        val leftDot = awayX * cos(radians) + awayZ * sin(radians)
        return if (abs(leftDot) < 0.1) null else if (leftDot > 0.0) 1 else -1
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
        if (hasFloorAlong(level, here, other, buffer)) return -wanted
        val sideNear = hasFloor(level, here.add(side.scale(0.9)), VOID_DEPTH)
        val otherNear = hasFloor(level, here.add(other.scale(0.9)), VOID_DEPTH)
        return when {
            sideNear -> wanted
            otherNear -> -wanted
            else -> 0
        }
    }

    /**
     * Distance up to [maxDistance] along [direction] from [here] before the first void drop.
     *
     * @agent gemini-4-neon
     */
    fun voidEdgeDistance(level: Level, here: Vec3, direction: Vec3, maxDistance: Double): Double =
        voidEdgeDistance(here, direction, maxDistance) { hasFloor(level, it, VOID_DEPTH) }

    fun voidEdgeDistance(here: Vec3, direction: Vec3, maxDistance: Double, hasGround: (Vec3) -> Boolean): Double {
        var step = 0.5
        while (step <= maxDistance) {
            if (!hasGround(here.add(direction.scale(step)))) return step - 0.5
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
        for (i in 0 until INLAND_DIRS) {
            val angle = i * (2.0 * PI / INLAND_DIRS)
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
     * Unit horizontal vector pointing away from nearby void edges toward open ground; null when no void drop lies
     * within [scan] blocks.
     *
     * @agent gemini-4-neon
     */
    fun inlandDirection(level: Level, here: Vec3, scan: Double = INLAND_SCAN): Vec3? =
        inlandDirection(here, scan) { hasFloor(level, it, VOID_DEPTH) }

    fun inlandDirection(here: Vec3, scan: Double = INLAND_SCAN, hasGround: (Vec3) -> Boolean): Vec3? {
        var x = 0.0
        var z = 0.0
        var sawEdge = false
        for (i in 0 until INLAND_DIRS) {
            val angle = i * (2.0 * PI / INLAND_DIRS)
            val dx = cos(angle)
            val dz = sin(angle)
            val clearance = voidEdgeDistance(here, Vec3(dx, 0.0, dz), scan, hasGround)
            if (clearance < scan) sawEdge = true
            x += dx * clearance
            z += dz * clearance
        }
        if (!sawEdge) return null
        val len = hypot(x, z)
        return if (len < 0.2) null else Vec3(x / len, 0.0, z / len)
    }

    /**
     * Whether two or more orthogonal directions from [point] reach a void drop within [threshold] blocks.
     *
     * @agent gemini-4-neon
     */
    fun isCornerNear(point: Vec3, threshold: Double, hasGround: (Vec3) -> Boolean): Boolean {
        var nearEdges = 0
        for (i in 0 until 4) {
            val angle = i * (PI / 2.0)
            if (voidEdgeDistance(point, Vec3(cos(angle), 0.0, sin(angle)), threshold, hasGround) < threshold) {
                nearEdges++
            }
        }
        return nearEdges >= 2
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
        ringCentre: Vec3? = null,
    ): Vec3? {
        val outnumbered = flankers.isNotEmpty()
        val hasFloor = { p: Vec3 -> hasFloor(level, p, VOID_DEPTH) }
        val isWall = { p: Vec3 -> isWallAt(level, p) }
        if (ringCentre != null && !outnumbered) {
            val pushed = Aiming.horizontal(here, ringCentre) > 2.0 &&
                distance <= 5.5 &&
                canKnockOff(attacker, here, hasFloor, isWall, 4.2)
            return ringCentre.takeIf { pushed }
        }
        val reach = if (outnumbered) 7.5 else 5.5
        val carry = if (outnumbered) 8.0 else KNOCKBACK_CARRY
        val byTarget = distance <= reach && canKnockOff(attacker, here, hasFloor, isWall, carry)
        val byFlanker = flankers.any {
            Aiming.horizontal(here, it.position()) <= reach &&
                canKnockOff(it.position(), here, hasFloor, isWall, carry)
        }
        if (!byTarget && !byFlanker) return null
        return ringCentre ?: inlandDirection(level, here)?.let { here.add(it.scale(6.0)) }
            ?: groundCentre(here, hasFloor)
    }

    /**
     * Escape unit vector inland from [here] along [inland], curving sideways around any close opponent standing
     * directly between the fighter and the arena interior.
     *
     * @agent gemini-4-neon
     */
    fun escapeDirection(level: Level, here: Vec3, inland: Vec3, opponents: List<LivingEntity>): Vec3 {
        val blocked = opponents.any { opp ->
            val dx = opp.x - here.x
            val dz = opp.z - here.z
            val dist = hypot(dx, dz)
            dist in 0.5..4.8 && (dx * inland.x + dz * inland.z) / dist > 0.7
        }
        if (!blocked) return inland
        val left = Vec3(-inland.z, 0.0, inland.x)
        val right = Vec3(inland.z, 0.0, -inland.x)
        val diagLeft = inland.add(left).normalize()
        val diagRight = inland.add(right).normalize()
        val leftScore = voidEdgeDistance(level, here, diagLeft, INLAND_SCAN) +
            clearanceFrom(here, diagLeft, opponents)
        val rightScore = voidEdgeDistance(level, here, diagRight, INLAND_SCAN) +
            clearanceFrom(here, diagRight, opponents)
        return if (leftScore >= rightScore) diagLeft else diagRight
    }

    private fun clearanceFrom(here: Vec3, dir: Vec3, opponents: List<LivingEntity>): Double {
        var score = 0.0
        for (opp in opponents) {
            val dx = opp.x - here.x
            val dz = opp.z - here.z
            val dist = hypot(dx, dz).coerceAtLeast(0.5)
            score -= (dx * dir.x + dz * dir.z) / dist * (4.0 / dist)
        }
        return score
    }

    /**
     * Whether a sprint hit from [here] would knock [target] off a void edge.
     *
     * @agent gemini-4-neon
     */
    fun canKnockOffTarget(level: Level, here: Vec3, target: Vec3): Boolean =
        canKnockOff(here, target, { hasFloor(level, it, VOID_DEPTH) }, { isWallAt(level, it) }, 4.5)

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
