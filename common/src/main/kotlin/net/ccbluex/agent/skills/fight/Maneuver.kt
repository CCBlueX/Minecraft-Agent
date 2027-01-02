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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.isWall

/**
 * Keys the fighter could press this tick and the [position] they lead to, as [Tactics.moves] scores them.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Maneuver internal constructor(
    public val forward: Int,
    public val strafe: Int,
    public val position: Vec3,
    public val isWeaving: Boolean,
    public val situation: Situation,
    internal val danger: Double,
) {
    public fun distanceTo(entity: LivingEntity): Double =
        Aiming.horizontal(position, entity.position()) - entity.bbWidth / 2
}

/**
 * What the fighter sees around it this tick while it chooses a [Maneuver].
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Situation internal constructor(
    public val level: Level,
    public val rules: Rules,
    public val target: LivingEntity,
    public val others: List<LivingEntity>,
    public val range: Double,
    public val isReady: Boolean,
    public val blasts: List<Vec3>,
) {
    public val opponents: List<LivingEntity> = others + target
    private val ground = HashMap<BlockPos, Boolean>()
    private val walls = HashMap<BlockPos, Boolean>()

    public fun hasGround(point: Vec3): Boolean = ground.getOrPut(BlockPos.containing(point)) {
        EdgeGuard.hasFloor(level, point, EdgeGuard.VOID_DEPTH)
    }

    /** @agent gemini-4-neon */
    internal fun isWall(point: Vec3): Boolean = walls.getOrPut(BlockPos.containing(point)) {
        level.isWall(point)
    }
}

/** @agent claude-opus-5-6 */
internal object Maneuvers {

    const val KNOCKBACK = 6.0
    private const val VOID_MARGIN = 2.0

    val DEFAULT: List<Factor<Maneuver>> = listOf(
        Factor("range", 1.0, ::range),
        Factor("crowd", 1.0, ::crowd),
        Factor("danger", 6.0) { move -> -move.danger },
        Factor("edge", 2.0, ::edge),
        Factor("void", 1.0, ::void),
        Factor("push", 0.5, ::push),
        Factor("ring", 0.1) { move ->
            move.situation.rules.ringCentre?.let { -Aiming.horizontal(move.position, it) } ?: 0.0
        },
        Factor("blast", 2.0) { move ->
            move.situation.blasts.sumOf { (Aiming.horizontal(move.position, it) - 5.0).coerceAtMost(0.0) }
        },
        Factor("weave", 2.0) { move -> if (move.isWeaving) 1.0 else 0.0 },
    )

    private fun range(move: Maneuver): Double {
        val over = move.distanceTo(move.situation.target) - move.situation.range
        return if (over < 0) over else if (move.situation.isReady) -over else -over / 2
    }

    private fun crowd(move: Maneuver): Double {
        val nearest = move.situation.others.minOfOrNull(move::distanceTo) ?: return 0.0
        return (nearest - 3.8).coerceAtMost(0.0)
    }

    private fun edge(move: Maneuver): Double =
        move.situation.opponents.sumOf { -drop(move.situation, it.position(), move.position) }

    private fun push(move: Maneuver): Double =
        drop(move.situation, move.position, move.situation.target.position())

    /** @agent gemini-4-neon */
    private fun void(move: Maneuver): Double {
        val situation = move.situation
        if (!situation.rules.guardsEdges) return 0.0
        return EdgeGuard.nearestVoidDistance(
            move.position, VOID_MARGIN, situation::hasGround, situation::isWall,
        ) - VOID_MARGIN
    }

    /** @agent gemini-4-neon */
    private fun drop(situation: Situation, from: Vec3, at: Vec3): Double {
        val way = at.subtract(from).multiply(1.0, 0.0, 1.0)
        if (!situation.rules.guardsEdges || way.lengthSqr() < 1e-4) return 0.0
        val carry = if (situation.others.isEmpty()) KNOCKBACK else 3.0
        return carry - EdgeGuard.voidEdgeDistance(
            here = at,
            direction = way.normalize(),
            maxDistance = carry,
            hasGround = situation::hasGround,
            isWall = situation::isWall,
        )
    }
}
