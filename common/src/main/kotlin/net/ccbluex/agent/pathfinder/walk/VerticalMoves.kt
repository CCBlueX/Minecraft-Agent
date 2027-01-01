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

package net.ccbluex.agent.pathfinder.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.component1
import net.ccbluex.agent.math.component2
import net.ccbluex.agent.math.component3
import net.ccbluex.agent.math.ifNaN
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.terrain.isScaffolding
import kotlin.math.ceil

/**
 * Emits climbing moves up and down ladders or vines, pillaring up, digging down, and crouch-level moves.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Moves.climb() {
    val (x, y, z) = from
    if (!terrain.isClimbable(x, y, z)) {
        if (terrain.isScaffolding(x, y - 1, z) && nodes.climbs(x, y - 1, z)) {
            changes.clear()
            emit(x, y - 1, z, Move.CLIMB_DOWN, Costs.CLIMB_DOWN)
        }
        return
    }

    changes.clear()
    val canClimbUp = abilities.jumpClimbs || terrain.climbSide(x, y, z) != null
    if (canClimbUp && (nodes.climbs(x, y + 1, z) || nodes.stands(x, y + 1, z))) {
        emit(x, y + 1, z, Move.CLIMB_UP, Costs.CLIMB_UP)
    }
    if (nodes.climbs(x, y - 1, z)) {
        emit(x, y - 1, z, Move.CLIMB_DOWN, Costs.CLIMB_DOWN)
    } else if (!fromStands && terrain.isPassable(x, y - 1, z)) {
        val landing = nodes.landing(x, y - 1, z, fromHeight) ?: return
        val blocks = ceil(landing.drop).toInt()
        val landingCost = Costs.landing(nodes.floorBlock(x, z, fromHeight - landing.drop), landing.drop)
        emit(x, landing.y, z, Move.FALL, Costs.fall(blocks) + landingCost + landing.damage * Costs.HURT)
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun Moves.pillar() {
    val (x, y, z) = from
    if (!canJump || !terrain.isPassable(x, y, z) || !nodes.isPlaceable(x, y, z)) {
        return
    }

    changes.clear()
    if (!changes.passOrBreak(x, y + 2, z)) {
        return
    }

    changes.places += BlockPos(x, y, z)
    emit(x, y + 1, z, Move.PILLAR, Costs.JUMP + Costs.PLACE + changes.breakCost)
}

/**
 * @agent gemini-4-neon
 */
internal fun Moves.downward() {
    val (x, y, z) = from
    if (terrain.isPassable(x, y - 1, z)) {
        return
    }

    changes.clear()
    val ticks = changes.breakTicks(x, y - 1, z, floor = true)
    if (ticks.isNaN() || nodes.floorTop(x, y - 1, z).isNaN()) {
        return
    }

    changes.breaks += BlockPos(x, y - 1, z)
    emit(x, y - 1, z, Move.DOWNWARD, ticks + Costs.BREAK_OVERHEAD + Costs.fall(1))
}

/**
 * Level moves out of a gap only a crouching player fits, where there is no room to jump.
 *
 * @agent gemini-4-neon
 */
internal fun Moves.crouchMoves() {
    val y = from.y
    changes.clear()
    for (side in Direction.Plane.HORIZONTAL) {
        val tx = from.x + side.stepX
        val tz = from.z + side.stepZ
        val top = terrain.standHeight(tx, y, tz).ifNaN { terrain.crouchHeight(tx, y, tz) }
        if (!top.isNaN() && top - fromHeight <= Terrain.STEP_HEIGHT) {
            emit(tx, y, tz, Move.TRAVERSE, Costs.SNEAK)
        }
    }
}
