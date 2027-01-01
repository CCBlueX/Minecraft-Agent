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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Vec3

/**
 * Where a player gets to tick by tick. It asks for the [next] position only as far as someone wants to know.
 *
 * From LiquidBounce: [AutoBowPredictedPath.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPredictedPath.kt#L57-L122)
 *
 * @agent claude-opus-5-6
 */
internal class Trajectory(private val next: (tick: Int) -> Vec3) {

    private val positions = ArrayList<Vec3>()

    private operator fun get(tick: Int): Vec3 {
        while (positions.size <= tick) {
            positions += next(positions.size)
        }
        return positions[tick]
    }

    fun positionAt(ticks: Double): Vec3 {
        val clamped = ticks.coerceIn(0.0, TICKS.toDouble())
        val tick = clamped.toInt()
        return if (tick == TICKS) this[tick] else this[tick].lerp(this[tick + 1], clamped - tick)
    }

    companion object {
        const val TICKS = 42
    }
}
