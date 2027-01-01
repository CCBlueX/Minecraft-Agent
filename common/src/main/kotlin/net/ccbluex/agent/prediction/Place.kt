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
 * How likely the [feet] of a player are about there, off by [deviation] along each axis.
 *
 * @agent claude-opus-5-6
 */
internal class Place(
    val weight: Double,
    val feet: Vec3,
    private val deviation: Vec3,
    private val correlation: Double = 0.0,
) {
    fun weighed(share: Double) = Place(weight * share, feet, deviation, correlation)

    fun risen(blocks: Double) = Place(weight, feet.add(0.0, blocks, 0.0), deviation, correlation)

    fun varianceAlong(direction: Vec3): Double {
        val x = direction.x * deviation.x
        val y = direction.y * deviation.y
        val z = direction.z * deviation.z
        return x * x + y * y + z * z + 2.0 * x * z * correlation.coerceIn(-0.98, 0.98)
    }
}
