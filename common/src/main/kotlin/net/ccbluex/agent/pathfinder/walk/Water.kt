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

import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.terrain.hasRoom
import net.ccbluex.agent.world.entity.Entity.Companion.SWIMMING_BB_HEIGHT
import net.ccbluex.agent.world.entity.Entity.Companion.TOTAL_AIR_SUPPLY

/**
 * Where a swimmer fits in water: upright, or submerged in the swimming pose, which needs sprinting.
 *
 * From LiquidBounce: [Water.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Water.kt#L28-L42)
 *
 * @agent claude-opus-5-5
 */
internal class Water(private val terrain: Terrain, canSprint: Boolean) {

    private val canDive = canSprint && terrain.level.mechanics.hasLowPoses

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    fun fits(x: Int, y: Int, z: Int) = terrain.isWater(x, y, z) &&
        (!isLow(x, y, z) || canDive && isSubmerged(x, y, z) && terrain.hasRoom(x, y, z, SWIMMING_HEIGHT))

    fun isLow(x: Int, y: Int, z: Int) = !terrain.hasRoom(x, y, z)

    fun isSubmerged(x: Int, y: Int, z: Int) = terrain.isWater(x, y + 1, z) || !terrain.isPassable(x, y + 1, z)

    companion object {
        private const val SWIMMING_HEIGHT = SWIMMING_BB_HEIGHT.toDouble()
        const val MAX_AIR = TOTAL_AIR_SUPPLY
        private const val AIR_MARGIN = 2

        /**
         * @agent claude-opus-5-6
         */
        fun movesUnderwater(air: Int, airPerTick: Float): Int =
            if (airPerTick <= 0) Int.MAX_VALUE else ((air / AIR_MARGIN).toDouble() / airPerTick / Costs.SWIM).toInt()
    }

}

/**
 * Swims into the water block; the swimming pose, which needs sprinting, only goes on from water.
 *
 * @agent gemini-4-neon
 */
internal fun Moves.swimInto(tx: Int, ty: Int, tz: Int) {
    if (!nodes.swims(tx, ty, tz) || nodes.water.isLow(tx, ty, tz) && !nodes.swims(from.x, from.y, from.z)) {
        return
    }

    changes.clear()
    val sprints = abilities.canSprint && ty == from.y && nodes.water.isSubmerged(tx, ty, tz)
    emit(tx, ty, tz, Move.SWIM, if (sprints) Costs.SPRINT_SWIM else Costs.SWIM)
}

/**
 * @agent gemini-4-neon
 */
internal fun Moves.swimOut(tx: Int, tz: Int) {
    val y = from.y
    changes.clear()
    if (nodes.stands(tx, y, tz)) {
        emit(tx, y, tz, Move.SWIM, Costs.SWIM)
    } else if (nodes.stands(tx, y + 1, tz) && terrain.isPassable(from.x, y + 2, from.z)) {
        emit(tx, y + 1, tz, Move.SWIM, Costs.SWIM + Costs.JUMP)
    }
}
