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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Evaluates candidate horizontal headings for outnumbered kiting: balances void/wall clearance, inland pull,
 * opponent avoidance, and single-file line-up geometry.
 *
 * @agent gemini-4-neon
 */
internal object Spacing {

    data class Query(
        val here: Vec3,
        val focus: LivingEntity,
        val closeThreats: List<LivingEntity>,
        val hereEdge: Double,
        val hereSpace: Double,
        val guardsEdges: Boolean,
        val lastDir: Vec3?,
    )

    data class Mode(
        val armed: Boolean,
        val recharging: Boolean,
        val isPassable: (Vec3) -> Boolean,
    )

    private data class Field(
        val opponents: List<LivingEntity>,
        val inland: Vec3?,
        val inlandBlocked: Boolean,
    )

    const val SAFE_CORE_SCAN = 8.0
    const val SAFE_CORE_MARGIN = 7.5
    const val URGENT_EDGE_MARGIN = 5.5
    const val PINCER_DOT = -0.15

    fun bestDirection(query: Query, mode: Mode): Vec3? {
        val opponents = buildList(query.closeThreats.size + 1) {
            add(query.focus)
            addAll(query.closeThreats)
        }
        val inland = if (query.hereSpace < SAFE_CORE_MARGIN) {
            EdgeGuard.inlandDirection(query.here, hasGround = mode.isPassable)
        } else {
            null
        }
        val field = Field(
            opponents = opponents,
            inland = inland,
            inlandBlocked = inland != null && isInlandBlocked(query.here, inland, opponents),
        )
        var bestDir: Vec3? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (index in 0 until DIRECTIONS) {
            val angle = index * (2.0 * PI / DIRECTIONS)
            val dir = Vec3(cos(angle), 0.0, sin(angle))
            val score = scoreDirection(query, mode, dir, field) ?: continue
            if (score > bestScore) {
                bestScore = score
                bestDir = dir
            }
        }
        return bestDir
    }

    fun horizontalUnit(from: Vec3, to: Vec3): Vec3? {
        val dx = to.x - from.x
        val dz = to.z - from.z
        val len = hypot(dx, dz)
        return if (len < 0.1) null else Vec3(dx / len, 0.0, dz / len)
    }

    private fun scoreDirection(query: Query, mode: Mode, dir: Vec3, field: Field): Double? {
        val clearance = EdgeGuard.voidEdgeDistance(query.here, dir, 9.0, mode.isPassable)
        if (clearance < 2.0) return null
        val oppScale = opponentScale(query.hereSpace, mode.armed, query.closeThreats.size)
        val groupNorm = (field.opponents.size / 2.0).coerceAtLeast(1.0)
        var score = clearance - terrainPenalty(query, mode.isPassable, dir) + inlandBonus(query, mode, dir, field)
        for (opponent in field.opponents) {
            score -= opponentPenalty(
                here = query.here, dir = dir, opponent = opponent,
                oppScale = oppScale, armed = mode.armed, recharging = mode.recharging,
            ) / groupNorm
        }
        val wantLineUp = mode.armed || query.closeThreats.size >= 2 && query.hereEdge >= 7.2
        if (wantLineUp) score += lineUpBonus(query.here, dir, query.focus, query.closeThreats) * oppScale
        query.lastDir?.let { score += dir.dot(it) * 2.8 }
        return score
    }

    private fun opponentScale(hereSpace: Double, armed: Boolean, threats: Int): Double {
        val urgentEdge = urgentEdgeMargin(armed, threats)
        return when {
            hereSpace >= SAFE_CORE_MARGIN -> 1.0
            hereSpace < urgentEdge -> if (armed) 0.45 else 0.4
            else -> 0.7
        }
    }

    private fun urgentEdgeMargin(armed: Boolean, threats: Int): Double = when {
        armed -> URGENT_EDGE_MARGIN
        threats >= 2 -> 5.6
        else -> 4.8
    }

    private fun inlandBonus(query: Query, mode: Mode, dir: Vec3, field: Field): Double {
        val inland = field.inland ?: return 0.0
        val urgentEdge = urgentEdgeMargin(mode.armed, query.closeThreats.size)
        val useTangent = field.inlandBlocked && (mode.armed || query.hereSpace < urgentEdge)
        val basePull = when {
            query.hereSpace < urgentEdge -> if (mode.armed) 9.5 else 8.5
            mode.armed -> 3.8
            else -> 3.2
        }
        val pull = if (useTangent) basePull * 0.45 else basePull
        var bonus = dir.dot(inland) * (SAFE_CORE_MARGIN - query.hereSpace) * pull
        if (useTangent) bonus += abs(dir.x * -inland.z + dir.z * inland.x) * if (mode.armed) 28.0 else 22.0
        return bonus
    }

    private fun isInlandBlocked(here: Vec3, inland: Vec3, opponents: List<LivingEntity>): Boolean =
        opponents.any { opp ->
            val dx = opp.x - here.x
            val dz = opp.z - here.z
            val dist = hypot(dx, dz)
            dist in 0.5..6.5 && (dx * inland.x + dz * inland.z) / dist > 0.42
        }

    private fun lineUpBonus(
        here: Vec3, dir: Vec3, focus: LivingEntity, closeThreats: List<LivingEntity>,
    ): Double {
        val next = here.add(dir.scale(2.8))
        val toFocus = horizontalUnit(next, focus.position()) ?: return 0.0
        val focusNext = Aiming.horizontal(next, focus.position())
        var bonus = 0.0
        var minOther = Double.MAX_VALUE
        for (other in closeThreats) {
            val otherNext = Aiming.horizontal(next, other.position())
            minOther = minOf(minOther, otherNext)
            val toOther = horizontalUnit(next, other.position()) ?: continue
            val align = toFocus.dot(toOther)
            val depthGap = otherNext - focusNext
            bonus += when {
                align > 0.65 && depthGap > 0.5 -> align * minOf(3.5, depthGap) * 7.5
                align > 0.3 && depthGap > 0.4 -> align * minOf(3.0, depthGap) * 4.5
                align < PINCER_DOT -> align * 18.0
                else -> 0.0
            }
        }
        if (focusNext in 3.4..4.8 && minOther >= 4.8) bonus += 5.0
        return bonus
    }

    private fun terrainPenalty(query: Query, isPassable: (Vec3) -> Boolean, dir: Vec3): Double {
        val ahead = query.here.add(dir.scale(2.5))
        val aheadSpace = EdgeGuard.nearestVoidDistance(ahead, SAFE_CORE_SCAN, isPassable)
        val farSpace = EdgeGuard.nearestVoidDistance(query.here.add(dir.scale(4.5)), SAFE_CORE_SCAN, isPassable)
        val voidMode = query.guardsEdges && query.hereEdge < SAFE_CORE_SCAN
        var penalty = spaceDeficitPenalty(minOf(aheadSpace, farSpace), query.hereSpace, voidMode)
        val edgeVeto = if (query.closeThreats.size >= 2) 5.0 else 4.2
        if (voidMode && query.hereEdge < edgeVeto && aheadSpace < query.hereEdge - 0.2) penalty += 60.0
        if (EdgeGuard.isCornerNear(ahead, 5.5, isPassable)) penalty += if (voidMode) 38.0 else 28.0
        return penalty
    }

    private fun spaceDeficitPenalty(worst: Double, hereSpace: Double, voidMode: Boolean): Double = when {
        worst < 4.0 && worst <= hereSpace -> if (voidMode) 75.0 else 42.0
        worst < SAFE_CORE_MARGIN -> {
            val deficit = SAFE_CORE_MARGIN - worst
            deficit * deficit * if (voidMode) 3.8 else 2.2
        }
        else -> 0.0
    }

    private fun opponentPenalty(
        here: Vec3, dir: Vec3, opponent: LivingEntity, oppScale: Double, armed: Boolean, recharging: Boolean,
    ): Double {
        val toOpp = Vec3(opponent.x - here.x, 0.0, opponent.z - here.z)
        val dist = toOpp.length().coerceAtLeast(0.5)
        val dot = dir.dot(toOpp) / dist
        val close = if (dist < 4.8 && dot > if (armed) 0.05 else 0.1) 16.0 * dot else 0.0
        val rechargeBack = if (armed && recharging && dist < 5.0) dot * 22.0 else 0.0
        return (dot * (14.0 / dist) + close + rechargeBack) * oppScale + blockingPenalty(dist, dot, armed)
    }

    private fun blockingPenalty(dist: Double, dot: Double, armed: Boolean): Double {
        val minDot = if (armed) 0.4 else 0.45
        if (dist >= 6.0 || dot <= minDot) return 0.0
        val offset = if (armed) 0.3 else 0.35
        val scale = if (armed) 48.0 else 42.0
        val floorDist = if (armed) 1.3 else 1.4
        return (dot - offset) * (scale / dist.coerceAtLeast(floorDist))
    }

    private const val DIRECTIONS = 12
}
