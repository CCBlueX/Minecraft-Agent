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

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.walk.isHeadClear
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Outnumbered single-file kiting: escapes multi-opponent pincers and orbits inside safe inland ground while attacks
 * recharge or targets are invulnerable, then flicks early onto the leading pursuer for a sprint-knockback hit.
 *
 * @agent gemini-4-neon
 */
internal class Kiting(private val fight: BuiltInFight) {

    private var lastDir: Vec3? = null
    private val floorCache = Long2ByteOpenHashMap()
    private var floorBaseY = 0

    fun stop() {
        lastDir = null
        floorCache.clear()
    }

    private fun hasGround(point: Vec3): Boolean {
        val x = Mth.floor(point.x)
        val z = Mth.floor(point.z)
        val key = BlockPos.asLong(x, 0, z)
        val cached = floorCache.get(key)
        if (cached != 0.toByte()) return cached > 0
        val probe = Vec3(x + 0.5, floorBaseY.toDouble(), z + 0.5)
        val solid = EdgeGuard.hasFloor(fight.body.level, probe, EdgeGuard.VOID_DEPTH)
        floorCache.put(key, if (solid) 1 else -1)
        return solid
    }

    /**
     * Drives outnumbered kiting when two or more active opponents threaten the fighter; returns true when kiting
     * took over steering this tick.
     */
    fun tick(focus: LivingEntity, threats: List<LivingEntity>): Boolean {
        val here = fight.player.position()
        val closeThreats = activeCloseThreats(here, threats)
        if (closeThreats.isEmpty()) {
            lastDir = null
            return false
        }
        floorCache.clear()
        floorBaseY = Mth.floor(here.y)
        return drive(here, focus, closeThreats)
    }

    private fun activeCloseThreats(here: Vec3, threats: List<LivingEntity>): List<LivingEntity> =
        if (fight.skillLevel.technique < 0.5 || fight.runner.active != null || !fight.rules.attacks) {
            emptyList()
        } else {
            threats.filter { Aiming.horizontal(here, it.position()) <= ACTIVE_RANGE }
        }

    private fun drive(here: Vec3, focus: LivingEntity, closeThreats: List<LivingEntity>): Boolean {
        val focusDist = fight.reachDistance(focus)
        val nearestOther = closeThreats.minOf { Aiming.horizontal(here, it.position()) }
        val hereEdge = if (fight.rules.guardsEdges) {
            EdgeGuard.nearestVoidDistance(here, SAFE_CORE_SCAN, ::hasGround)
        } else {
            SAFE_CORE_SCAN
        }
        if (shouldFinishEdge(here, focus, focusDist, nearestOther, hereEdge)) return false
        if (airInlandBrake(here, focus)) return true
        return steerOrLunge(
            here = here, focus = focus, closeThreats = closeThreats,
            focusDist = focusDist, nearestOther = nearestOther, hereEdge = hereEdge,
        )
    }

    private fun steerOrLunge(
        here: Vec3, focus: LivingEntity, closeThreats: List<LivingEntity>,
        focusDist: Double, nearestOther: Double, hereEdge: Double,
    ): Boolean {
        val riskyEdge = isRiskyEdge(here, focus, hereEdge)
        val commitTurn = shouldTurnIn(
            here = here,
            focus = focus,
            focusDist = focusDist,
            nearestOther = nearestOther,
            hereEdge = hereEdge,
            pincered = isPincered(here, focus, closeThreats),
            riskyEdge = riskyEdge,
        )
        val turnIn = commitTurn || focusDist <= fight.swingReach() + PEEL_IN_REACH &&
            isVulnerable(focus) && isAlmostReady()
        val yawToFocus = abs(
            Mth.wrapDegrees(Aiming.rotation(fight.player.eyePosition, focus.eyePosition).yRot - fight.yRot),
        )
        if (commitTurn && canLungeNow(focus, focusDist, yawToFocus)) return false
        val dir = bestDirection(here, buildList(closeThreats.size + 1) { add(focus); addAll(closeThreats) }, hereEdge)
            ?: return false
        lastDir = dir
        val minJumpOpp = if (closeThreats.size >= 2) SPRINT_JUMP_CROWD_MIN else SPRINT_JUMP_OPP_MIN
        val sprintJump = !turnIn && minOf(focusDist, nearestOther) >= minJumpOpp && canSprintJump(here, dir, hereEdge)
        steerAlong(here = here, dir = dir, focus = focus, turnIn = turnIn, sprintJump = sprintJump)
        return true
    }

    private fun airInlandBrake(here: Vec3, focus: LivingEntity): Boolean {
        if (fight.player.onGround() || fight.player.hurtTime <= 0 || !fight.rules.guardsEdges) return false
        val inland = EdgeGuard.inlandDirection(here, hasGround = ::hasGround) ?: return false
        steerAlong(here = here, dir = inland, focus = focus, turnIn = false)
        return true
    }

    private fun canSprintJump(here: Vec3, dir: Vec3, hereEdge: Double): Boolean {
        if (!fight.player.onGround() || fight.player.hurtTime > 0) return false
        if (fight.rules.guardsEdges) {
            val clearance = EdgeGuard.voidEdgeDistance(here, dir, SPRINT_JUMP_CLEARANCE, ::hasGround)
            if (hereEdge < SPRINT_JUMP_EDGE_MIN || clearance < SPRINT_JUMP_CLEARANCE) return false
        }
        return fight.player.isHeadClear(1.0)
    }

    private fun isVulnerable(focus: LivingEntity): Boolean {
        val lead = (fight.body.latencyMillis / 50).coerceAtMost(2)
        return fight.cpsMode || focus.hurtTime <= lead + 3
    }

    private fun isAlmostReady(): Boolean = if (fight.cpsMode) {
        fight.tick >= fight.striking.nextAttack - 2
    } else {
        fight.body.attackStrength >= fight.striking.threshold - TURN_IN_MARGIN
    }

    private fun isRiskyEdge(here: Vec3, focus: LivingEntity, hereEdge: Double): Boolean =
        fight.rules.guardsEdges &&
            hereEdge < EDGE_TRADE_MIN &&
            EdgeGuard.canKnockOff(
                focus.position(),
                here,
                { EdgeGuard.hasFloor(fight.body.level, it, EdgeGuard.VOID_DEPTH) },
                EDGE_TRADE_CARRY,
            )

    private fun shouldFinishEdge(
        here: Vec3, focus: LivingEntity, focusDist: Double, nearestOther: Double, hereEdge: Double,
    ): Boolean = fight.rules.guardsEdges &&
        hereEdge >= EDGE_FINISH_OWN_MARGIN &&
        nearestOther > EDGE_FINISH_OTHER_RANGE &&
        focusDist <= EDGE_FINISH_RANGE &&
        EdgeGuard.canKnockOffTarget(fight.body.level, here, focus.position())

    private fun canLungeNow(focus: LivingEntity, focusDist: Double, yawToFocus: Float): Boolean {
        if (yawToFocus > LUNGE_YAW || focusDist > fight.swingReach() + LUNGE_MARGIN) return false
        val lead = (fight.body.latencyMillis / 50).coerceAtMost(2)
        val ready = if (fight.cpsMode) {
            fight.tick >= fight.striking.nextAttack - 1
        } else {
            fight.body.attackStrength >= fight.striking.threshold - LUNGE_CHARGE_MARGIN
        }
        val targetOpen = fight.cpsMode || focus.hurtTime <= lead + 1
        return ready && targetOpen
    }

    private fun shouldTurnIn(
        here: Vec3, focus: LivingEntity, focusDist: Double, nearestOther: Double,
        hereEdge: Double, pincered: Boolean, riskyEdge: Boolean,
    ): Boolean {
        if (!isVulnerable(focus) || !isAlmostReady() || focusDist > TURN_IN_RANGE) return false
        val level = fight.body.level
        val knockOff = fight.rules.guardsEdges &&
            hereEdge >= SAFE_KNOCKOFF_EDGE &&
            EdgeGuard.canKnockOffTarget(level, here, focus.position()) &&
            nearestOther > KNOCKOFF_OTHER_RANGE
        val finishCap = if (fight.hands.mainHand.isSword || fight.hands.mainHand.isAxe) FINISH_MELEE_HP else FINISH_HP
        val finish = Striking.life(focus) <= finishCap && focusDist <= fight.swingReach() + URGENT_MARGIN
        if (riskyEdge) {
            return knockOff || finish && nearestOther > EDGE_FINISH_OTHER_RANGE
        }
        val separated = !pincered && (
            nearestOther > focusDist + SEPARATION_MARGIN ||
                nearestOther > SAFE_OTHER_RANGE ||
                focusDist <= fight.swingReach() + 0.6
            )
        val emergencyPeel = focusDist <= fight.swingReach() ||
            focusDist <= fight.swingReach() + 0.2 && nearestOther > PEEL_OTHER_RANGE
        return knockOff || finish || separated || emergencyPeel
    }

    private fun isPincered(here: Vec3, focus: LivingEntity, threats: List<LivingEntity>): Boolean {
        val toFocus = horizontalUnit(here, focus) ?: return false
        return threats.any { other ->
            val dist = Aiming.horizontal(here, other.position())
            val toOther = horizontalUnit(here, other)
            dist <= PINCER_DETECT_RANGE && toOther != null && toFocus.dot(toOther) < PINCER_DOT
        }
    }

    private fun bestDirection(here: Vec3, opponents: List<LivingEntity>, hereEdge: Double): Vec3? {
        val guards = fight.rules.guardsEdges
        val inland = if (guards && hereEdge < SAFE_CORE_MARGIN) {
            EdgeGuard.inlandDirection(here, hasGround = ::hasGround)
        } else {
            null
        }
        var bestDir: Vec3? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (index in 0 until DIRECTIONS) {
            val angle = index * (2.0 * PI / DIRECTIONS)
            val dir = Vec3(cos(angle), 0.0, sin(angle))
            val score = scoreDirection(here, dir, opponents, hereEdge, inland) ?: continue
            if (score > bestScore) {
                bestScore = score
                bestDir = dir
            }
        }
        return bestDir
    }

    private fun scoreDirection(
        here: Vec3, dir: Vec3, opponents: List<LivingEntity>, hereEdge: Double, inland: Vec3?,
    ): Double? {
        val level = fight.body.level
        val guards = fight.rules.guardsEdges
        val clearance =
            if (guards) EdgeGuard.voidEdgeDistance(here, dir, CLEARANCE_SCAN, ::hasGround) else CLEARANCE_SCAN
        if (guards && clearance < 2.0) return null

        var score = clearance - terrainPenalty(level, here, dir, guards, hereEdge)
        val oppScale = when {
            !guards || hereEdge >= SAFE_CORE_MARGIN -> 1.0
            hereEdge < URGENT_EDGE_MARGIN -> 0.35
            else -> 0.65
        }
        if (inland != null) {
            val pull = if (hereEdge < URGENT_EDGE_MARGIN) 9.5 else 3.8
            score += dir.dot(inland) * (SAFE_CORE_MARGIN - hereEdge) * pull + orbitBonus(here, dir, inland, opponents)
        }
        for (opponent in opponents) score -= opponentPenalty(here, dir, opponent) * oppScale
        lastDir?.let { score += dir.dot(it) * 3.0 }
        return score
    }

    private fun orbitBonus(here: Vec3, dir: Vec3, inland: Vec3, opponents: List<LivingEntity>): Double {
        val blocked = opponents.any { opp ->
            val dx = opp.x - here.x
            val dz = opp.z - here.z
            val dist = hypot(dx, dz)
            dist in 0.5..6.5 && (dx * inland.x + dz * inland.z) / dist > 0.45
        }
        if (!blocked) return 0.0
        return abs(dir.x * -inland.z + dir.z * inland.x) * 16.0
    }

    private fun terrainPenalty(
        level: Level,
        here: Vec3,
        dir: Vec3,
        guards: Boolean,
        hereEdge: Double,
    ): Double {
        var penalty = 0.0
        if (guards) {
            val ahead = here.add(dir.scale(2.5))
            val aheadEdge = EdgeGuard.nearestVoidDistance(ahead, SAFE_CORE_SCAN, ::hasGround)
            val farAhead = here.add(dir.scale(4.5))
            val farEdge = EdgeGuard.nearestVoidDistance(farAhead, SAFE_CORE_SCAN, ::hasGround)
            val worst = minOf(aheadEdge, farEdge)
            if (worst < 4.0 && worst <= hereEdge) {
                penalty += 70.0
            } else if (worst < SAFE_CORE_MARGIN) {
                val deficit = SAFE_CORE_MARGIN - worst
                penalty += deficit * deficit * 3.5
            }
            if (EdgeGuard.isCornerNear(ahead, 5.5, ::hasGround)) penalty += 35.0
        }
        val feet = BlockPos.containing(here.add(dir.scale(1.2)))
        if (EdgeGuard.isSolid(level, feet) && EdgeGuard.isSolid(level, feet.above())) penalty += 18.0
        return penalty
    }

    private fun opponentPenalty(here: Vec3, dir: Vec3, opponent: LivingEntity): Double {
        val toOpp = Vec3(opponent.x - here.x, 0.0, opponent.z - here.z)
        val dist = toOpp.length().coerceAtLeast(0.5)
        val dot = dir.dot(toOpp) / dist
        val close = if (dist < 4.8 && dot > 0.1) 16.0 * dot else 0.0
        val blocking = if (dist < 6.0 && dot > 0.45) (dot - 0.35) * (42.0 / dist.coerceAtLeast(1.4)) else 0.0
        return dot * (14.0 / dist) + close + blocking
    }

    private fun steerAlong(
        here: Vec3, dir: Vec3, focus: LivingEntity, turnIn: Boolean, sprintJump: Boolean = false,
    ) {
        fight.moveControlled = true
        if (turnIn) {
            val aim = Aiming.rotation(fight.player.eyePosition, focus.eyePosition)
            fight.lookAt(aim, BuiltInFight.FLICK)
            if (canSprintPeel(here, focus, aim.yRot)) {
                fight.forward = 1f; fight.strafe = 0f; fight.sprint = true
            } else {
                fight.footwork.stepTowardsDirection(dir, weave = false)
            }
        } else {
            val targetYaw = dir.yRot
            fight.lookAt(ViewRotation(targetYaw, 0f), BuiltInFight.FLICK)
            if (abs(Mth.wrapDegrees(targetYaw - fight.yRot)) <= SPRINT_ALIGN_YAW) {
                fight.forward = 1f
                fight.strafe = 0f
                fight.sprint = true
                if (sprintJump) fight.jump = true
            } else {
                fight.footwork.stepTowardsDirection(dir, weave = false)
            }
        }
        if (fight.player.onGround() && fight.forward > 0f && EdgeGuard.hasStepUp(fight.body.level, here, dir)) {
            fight.jump = true
        }
    }

    private fun canSprintPeel(here: Vec3, focus: LivingEntity, aimYaw: Float): Boolean {
        val toFocus = horizontalUnit(here, focus) ?: return false
        val ready = fight.cpsMode || fight.body.attackStrength >= Striking.SPRINT_HIT
        val safeAhead = !fight.rules.guardsEdges || EdgeGuard.voidEdgeDistance(here, toFocus, 4.0, ::hasGround) >= 3.5
        return ready && safeAhead &&
            fight.reachDistance(focus) <= fight.swingReach() + PEEL_SPRINT_MARGIN &&
            abs(Mth.wrapDegrees(aimYaw - fight.yRot)) <= SPRINT_ALIGN_YAW
    }

    private fun horizontalUnit(here: Vec3, entity: LivingEntity): Vec3? {
        val dx = entity.x - here.x
        val dz = entity.z - here.z
        val len = hypot(dx, dz)
        return if (len < 0.1) null else Vec3(dx / len, 0.0, dz / len)
    }

    private companion object {
        const val DIRECTIONS = 12
        const val ACTIVE_RANGE = 10.0
        const val SPRINT_JUMP_OPP_MIN = 3.3
        const val SPRINT_JUMP_CROWD_MIN = 3.8
        const val SPRINT_JUMP_EDGE_MIN = 5.5
        const val SPRINT_JUMP_CLEARANCE = 8.5
        const val TURN_IN_MARGIN = 0.32
        const val LUNGE_CHARGE_MARGIN = 0.10
        const val TURN_IN_RANGE = 5.6
        const val LUNGE_YAW = 40f
        const val LUNGE_MARGIN = 1.6
        const val FINISH_HP = 10.0
        const val FINISH_MELEE_HP = 12.0
        const val PEEL_SPRINT_MARGIN = 0.55
        const val URGENT_MARGIN = 1.1
        const val SAFE_KNOCKOFF_EDGE = 4.5
        const val EDGE_TRADE_MIN = 5.5
        const val EDGE_TRADE_CARRY = 6.5
        const val KNOCKOFF_OTHER_RANGE = 3.2
        const val EDGE_FINISH_OWN_MARGIN = 4.5
        const val EDGE_FINISH_OTHER_RANGE = 3.4
        const val EDGE_FINISH_RANGE = 5.5
        const val PEEL_IN_REACH = 0.35
        const val URGENT_EDGE_MARGIN = 4.8
        const val SEPARATION_MARGIN = 0.7
        const val SAFE_OTHER_RANGE = 4.4
        const val PEEL_OTHER_RANGE = 3.5
        const val PINCER_DETECT_RANGE = 6.5
        const val PINCER_DOT = -0.15
        const val CLEARANCE_SCAN = 9.0
        const val SAFE_CORE_SCAN = 8.0
        const val SAFE_CORE_MARGIN = 7.5
        const val SPRINT_ALIGN_YAW = 35f
    }
}
