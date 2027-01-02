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
import net.ccbluex.agent.prediction.Place
import net.ccbluex.agent.prediction.PlayerPrediction

/**
 * A player [height] blocks tall at [pos], as far as it is known where it goes: by this library's own [prediction], by a
 * [mixture] of the host, or by both. Something at it leaves [lead] ticks after the position was known.
 *
 * @agent claude-opus-5-6
 */
internal class Target(
    val pos: Vec3,
    val height: Double,
    val halfWidth: Double,
    private val lead: Double,
    private val prediction: PlayerPrediction?,
    private val mixture: AnchoredMixture? = null,
) {
    val isStanding: Boolean get() = prediction?.isStanding == true
    val hasMixture: Boolean get() = mixture != null

    /**
     * Where its feet may be [ticks] after the shot.
     *
     * @agent gemini-4-neon
     */
    fun placesAfter(ticks: Double): List<Place> {
        val ahead = lead + ticks
        val own = prediction?.placesAfter(ahead).orEmpty()
        if (mixture == null) {
            return own
        }
        val mixed = mixture.placesAfter(ahead)
        if (mixed.isEmpty()) {
            return own
        }
        val share = if (prediction == null) 0.0 else mixture.ownShare(ticks, prediction)
        return own.map { it.weighed(share) } + mixed.map { it.weighed(1.0 - share) }
    }
}
