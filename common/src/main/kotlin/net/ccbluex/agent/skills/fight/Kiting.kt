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
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.yRot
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

    fun stop() {
        lastDir = null
    }

    /**
     * Drives outnumbered kiting when two or more active opponents threaten the fighter; returns true when kiting
     * took over steering this tick.
     */
    fun tick(focus: LivingEntity, threats: List<LivingEntity>): Boolean {
        if (fight.skillLevel.technique < 0.5 || fight.runner.active != null || !fight.rules.attacks) {
            lastDir = null
            return false
        }
        val here = fight.player.position()
        val closeThreats = threats.filter { Aiming.horizontal(here, it.position()) <= ACTIVE_RANGE }
        if (closeThreats.isEmpty()) {
            lastDir = null
            return false
        }
        val focusDist = fight.reachDistance(focus)
        val nearestOther = closeThreats.minOf { Aiming.horizontal(here, it.position()) }
        val hereEdge = if (fight.rules.guardsEdges) {
            EdgeGuard.nearestVoidDistance(fight.body.level, here, SAFE_CORE_SCAN)
        } else {
            SAFE_CORE_SCAN
        }
        if (shouldFinishEdge(here, focus, focusDist, nearestOther, hereEdge)) {
            return false
        }
        val pincered = isPincered(here, focus, closeThreats)
        val turnIn = shouldTurnIn(here, focus, focusDist, nearestOther, hereEdge, pincered)
        val yawToFocus = abs(
            Mth.wrapDegrees(Aiming.rotation(fight.player.eyePosition, focus.eyePosition).yRot - fight.yRot),
        )
        if (turnIn && yawToFocus <= LUNGE_YAW && focusDist <= fight.swingReach() + LUNGE_MARGIN) {
            return false
        }
        val opponents = ArrayList<LivingEntity>(closeThreats.size + 1).apply {
            add(focus)
            addAll(closeThreats)
        }
        val dir = bestDirection(here, opponents, hereEdge) ?: return false
        lastDir = dir
        steerAlong(here, dir, focus, turnIn)
        return true
    }

    private fun shouldFinishEdge(
        here: Vec3,
        focus: LivingEntity,
        focusDist: Double,
        nearestOther: Double,
        hereEdge: Double,
    ): Boolean = fight.rules.guardsEdges &&
        hereEdge >= EDGE_FINISH_OWN_MARGIN &&
        nearestOther > EDGE_FINISH_OTHER_RANGE &&
        focusDist <= EDGE_FINISH_RANGE &&
        EdgeGuard.canKnockOffTarget(fight.body.level, here, focus.position())

    private fun shouldTurnIn(
        here: Vec3,
        focus: LivingEntity,
        focusDist: Double,
        nearestOther: Double,
        hereEdge: Double,
        pincered: Boolean,
    ): Boolean {
        val lead = (fight.body.latencyMillis / 50).coerceAtMost(2)
        val vulnerable = fight.cpsMode || focus.hurtTime <= lead + 3
        val almostReady = if (fight.cpsMode) {
            fight.tick >= fight.striking.nextAttack - 2
        } else {
            fight.body.attackStrength >= fight.striking.threshold - TURN_IN_MARGIN
        }
        if (!vulnerable || !almostReady || focusDist > TURN_IN_RANGE) return false
        val knockOff = fight.rules.guardsEdges &&
            hereEdge >= SAFE_KNOCKOFF_EDGE &&
            EdgeGuard.canKnockOffTarget(fight.body.level, here, focus.position()) &&
            nearestOther > KNOCKOFF_OTHER_RANGE
        val finish = Striking.life(focus) <= FINISH_HP && focusDist <= fight.swingReach() + URGENT_MARGIN
        val separated = !pincered && (
            nearestOther > focusDist + SEPARATION_MARGIN ||
                nearestOther > SAFE_OTHER_RANGE ||
                focusDist <= fight.swingReach() + 0.6
            )
        val emergencyPeel = focusDist <= fight.swingReach() - 0.1 && nearestOther > PEEL_OTHER_RANGE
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
        val level = fight.body.level
        val guards = fight.rules.guardsEdges
        val inland = if (guards && hereEdge < SAFE_CORE_MARGIN) EdgeGuard.inlandDirection(level, here) else null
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
        here: Vec3,
        dir: Vec3,
        opponents: List<LivingEntity>,
        hereEdge: Double,
        inland: Vec3?,
    ): Double? {
        val level = fight.body.level
        val guards = fight.rules.guardsEdges
        val clearance = if (guards) {
            EdgeGuard.voidEdgeDistance(level, here, dir, CLEARANCE_SCAN)
        } else {
            CLEARANCE_SCAN
        }
        if (guards && clearance < MIN_CLEARANCE) return null

        var score = clearance * CLEARANCE_WEIGHT - terrainPenalty(level, here, dir, guards, hereEdge)
        if (inland != null) {
            score += dir.dot(inland) * (SAFE_CORE_MARGIN - hereEdge) * INLAND_PULL_WEIGHT
        }
        for (opponent in opponents) {
            score -= opponentPenalty(here, dir, opponent)
        }
        lastDir?.let { score += dir.dot(it) * CONTINUITY_WEIGHT }
        return score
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
            val ahead = here.add(dir.scale(CORE_PROBE))
            val aheadEdge = EdgeGuard.nearestVoidDistance(level, ahead, SAFE_CORE_SCAN)
            if (aheadEdge < HARD_EDGE_LIMIT && aheadEdge <= hereEdge) {
                penalty += HARD_EDGE_PENALTY
            } else if (aheadEdge < SAFE_CORE_MARGIN) {
                val deficit = SAFE_CORE_MARGIN - aheadEdge
                penalty += deficit * deficit * CORE_PENALTY_WEIGHT
            }
        }
        val feet = BlockPos.containing(here.add(dir.scale(WALL_PROBE)))
        if (EdgeGuard.isSolid(level, feet) && EdgeGuard.isSolid(level, feet.above())) {
            penalty += WALL_PENALTY
        }
        return penalty
    }

    private fun opponentPenalty(here: Vec3, dir: Vec3, opponent: LivingEntity): Double {
        val toOpp = Vec3(opponent.x - here.x, 0.0, opponent.z - here.z)
        val dist = toOpp.length().coerceAtLeast(0.5)
        val dot = dir.dot(toOpp) / dist
        val close = if (dist < CLOSE_REPEL_RANGE && dot > 0.1) CLOSE_REPEL_PENALTY * dot else 0.0
        val blocking = if (dist < BLOCK_CONE_RANGE && dot > BLOCK_CONE_DOT) {
            (dot - 0.35) * (BLOCK_CONE_WEIGHT / dist.coerceAtLeast(1.4))
        } else {
            0.0
        }
        return dot * (REPULSION / dist) + close + blocking
    }

    private fun steerAlong(here: Vec3, dir: Vec3, focus: LivingEntity, turnIn: Boolean) {
        fight.moveControlled = true
        if (turnIn) {
            fight.lookAt(Aiming.rotation(fight.player.eyePosition, focus.eyePosition), BuiltInFight.FLICK)
            fight.footwork.stepTowardsDirection(dir, weave = false)
        } else {
            val targetYaw = dir.yRot
            fight.lookAt(ViewRotation(targetYaw, 0f), BuiltInFight.FLICK)
            val yawDiff = abs(Mth.wrapDegrees(targetYaw - fight.yRot))
            if (yawDiff <= SPRINT_ALIGN_YAW) {
                fight.forward = 1f
                fight.strafe = 0f
                fight.sprint = true
            } else {
                fight.footwork.stepTowardsDirection(dir, weave = false)
            }
        }
        val feet = BlockPos.containing(here.add(dir.scale(0.8)))
        val stepUp = fight.player.onGround() && fight.forward > 0f &&
            EdgeGuard.isSolid(fight.body.level, feet) &&
            !EdgeGuard.isSolid(fight.body.level, feet.above()) &&
            !EdgeGuard.isSolid(fight.body.level, feet.above(2))
        if (stepUp) {
            fight.jump = true
        }
    }

    private fun horizontalUnit(here: Vec3, entity: LivingEntity): Vec3? {
        val dx = entity.x - here.x
        val dz = entity.z - here.z
        val len = hypot(dx, dz)
        return if (len < 0.1) null else Vec3(dx / len, 0.0, dz / len)
    }

    private companion object {
        const val DIRECTIONS = 16
        const val ACTIVE_RANGE = 8.5
        const val TURN_IN_MARGIN = 0.32
        const val TURN_IN_RANGE = 5.6
        const val LUNGE_YAW = 40f
        const val LUNGE_MARGIN = 1.6
        const val FINISH_HP = 7.0
        const val URGENT_MARGIN = 0.9
        const val SAFE_KNOCKOFF_EDGE = 5.5
        const val KNOCKOFF_OTHER_RANGE = 3.6
        const val EDGE_FINISH_OWN_MARGIN = 6.0
        const val EDGE_FINISH_OTHER_RANGE = 4.8
        const val EDGE_FINISH_RANGE = 5.5
        const val SEPARATION_MARGIN = 0.7
        const val SAFE_OTHER_RANGE = 4.4
        const val PEEL_OTHER_RANGE = 3.5
        const val PINCER_DETECT_RANGE = 6.5
        const val PINCER_DOT = -0.15
        const val CLEARANCE_SCAN = 9.0
        const val MIN_CLEARANCE = 2.0
        const val CLEARANCE_WEIGHT = 1.0
        const val CORE_PROBE = 2.5
        const val SAFE_CORE_SCAN = 8.0
        const val SAFE_CORE_MARGIN = 7.5
        const val CORE_PENALTY_WEIGHT = 3.5
        const val HARD_EDGE_LIMIT = 4.0
        const val HARD_EDGE_PENALTY = 70.0
        const val INLAND_PULL_WEIGHT = 3.2
        const val WALL_PROBE = 1.2
        const val WALL_PENALTY = 18.0
        const val REPULSION = 14.0
        const val CLOSE_REPEL_RANGE = 4.8
        const val CLOSE_REPEL_PENALTY = 16.0
        const val BLOCK_CONE_RANGE = 6.0
        const val BLOCK_CONE_DOT = 0.45
        const val BLOCK_CONE_WEIGHT = 42.0
        const val CONTINUITY_WEIGHT = 3.0
        const val SPRINT_ALIGN_YAW = 35f
    }
}
