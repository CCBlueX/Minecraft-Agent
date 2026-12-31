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
 * Positions tick by tick, from now on to [TICKS] ahead.
 *
 * From LiquidBounce: [AutoBowPredictedPath.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPredictedPath.kt#L57-L122)
 */
internal class Trajectory(val xs: DoubleArray, val ys: DoubleArray, val zs: DoubleArray) {

    fun positionAt(tick: Int): Vec3 = Vec3(xs[tick], ys[tick], zs[tick])

    /**
     * Between two ticks on the straight line; before the first and after the last tick where that one is.
     */
    fun positionAt(ticks: Double): Vec3 {
        val clamped = ticks.coerceIn(0.0, TICKS.toDouble())
        val tick = clamped.toInt().coerceAtMost(TICKS - 1)
        val share = clamped - tick
        return Vec3(
            xs[tick] + (xs[tick + 1] - xs[tick]) * share,
            ys[tick] + (ys[tick + 1] - ys[tick]) * share,
            zs[tick] + (zs[tick + 1] - zs[tick]) * share,
        )
    }

    companion object {
        const val TICKS = 42

        inline fun of(position: (tick: Int) -> Vec3): Trajectory {
            val xs = DoubleArray(TICKS + 1)
            val ys = DoubleArray(TICKS + 1)
            val zs = DoubleArray(TICKS + 1)
            for (tick in 0..TICKS) {
                val pos = position(tick)
                xs[tick] = pos.x
                ys[tick] = pos.y
                zs[tick] = pos.z
            }
            return Trajectory(xs, ys, zs)
        }
    }
}
