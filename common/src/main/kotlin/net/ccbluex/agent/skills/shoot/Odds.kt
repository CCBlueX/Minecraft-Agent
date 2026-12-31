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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.prediction.Mixture

/**
 * How likely an arrow hits a player, by what is known about where it is once the arrow gets there.
 */
internal interface Odds {

    /**
     * Where the player is now, as the server sent it.
     */
    val pos: Vec3

    /**
     * It stays there, so no block can come between.
     */
    val isStanding: Boolean

    /**
     * It takes a [Mixture] into account.
     */
    val hasMixture: Boolean

    /**
     * How likely [launch] hits on any [flight].
     */
    fun hitChance(launch: Launch, flight: Flight): Double

    /**
     * How likely the player goes where the shooter of [launch] could see it by the end of [flight].
     */
    fun visibleShare(launch: Launch, flight: Flight): Double
}

/**
 * The [flight] of [launch] that hits best by its [odds], with its [hitChance].
 */
internal class Solution(
    val launch: Launch,
    val odds: Odds,
    val flight: Flight,
    val hitChance: Double,
) {
    val rotation: ViewRotation get() = flight.rotation
}
