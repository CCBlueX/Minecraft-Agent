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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.component1
import net.ccbluex.agent.math.component2
import net.ccbluex.agent.math.component3
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.terrain.isOpen
import kotlin.math.max

private val DIAGONAL = Mth.SQRT_OF_TWO

private val DIAGONAL_X = intArrayOf(1, 1, -1, -1)
private val DIAGONAL_Z = intArrayOf(1, -1, 1, -1)

/**
 * Emits the moves across the open corners of the block: level, one block up and off an edge.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Moves.diagonalMoves() {
    for (i in DIAGONAL_X.indices) {
        val tx = from.x + DIAGONAL_X[i]
        val tz = from.z + DIAGONAL_Z[i]
        if (areCornersFree(tx, tz)) {
            changes.clear()
            diagonal(tx, tz)
            diagonalAscend(tx, tz)
            diagonalFall(tx, tz)
        }
    }
}

/**
 * Whether both blocks beside the way to [tx] [tz] have room for the player and nothing below that hurts.
 *
 * @agent gemini-4-neon
 */
private fun Moves.areCornersFree(tx: Int, tz: Int): Boolean {
    val (x, y, z) = from
    return terrain.isOpen(tx, y, z) && terrain.isOpen(x, y, tz) &&
        !terrain.isHazard(tx, y - 1, z) && !terrain.isHazard(x, y - 1, tz)
}

/**
 * From LiquidBounce: [Moves.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Moves.kt#L203-L216)
 *
 * @agent claude-opus-5-5
 */
private fun Moves.diagonal(tx: Int, tz: Int) {
    val y = from.y
    val top = terrain.standHeight(tx, y, tz)
    if (top.isNaN() || top - fromHeight > Terrain.STEP_HEIGHT || !canCross(tx, tz, max(fromHeight, top))) {
        return
    }
    emit(tx, y, tz, Move.DIAGONAL, DIAGONAL * walkCost(tx, tz, top, isWet(tx, tz)))
}

/**
 * @agent gemini-4-neon
 */
private fun Moves.diagonalAscend(tx: Int, tz: Int) {
    val (x, y, z) = from
    val ty = y + 1
    val top = terrain.standHeight(tx, ty, tz)
    val jump = jumpCost(top - fromHeight)
    if (jump.isNaN() || !terrain.isPassable(x, y + 2, z) || !canCross(tx, tz, top)) {
        return
    }
    if (terrain.isOpen(tx, ty, z) && terrain.isOpen(x, ty, tz)) {
        emit(tx, ty, tz, Move.ASCEND, DIAGONAL * walkCost(tx, tz, top) + jump)
    }
}

/**
 * @agent gemini-4-neon
 */
private fun Moves.diagonalFall(tx: Int, tz: Int) {
    val y = from.y
    if (!nodes.floorTop(tx, y, tz).isNaN() || terrain.isWater(tx, y, tz)) {
        return
    }
    if (terrain.isOpen(tx, y, tz) && canCross(tx, tz, fromHeight)) {
        emitFall(tx, tz, DIAGONAL.toDouble())
    }
}
