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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Place
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.prediction.Trail
import net.ccbluex.agent.prediction.Trust
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Player
import kotlin.math.exp

/**
 * A [mixture] of the host with each mode moved so that it leads through [pos], where [player] is now, and as likely as
 * it told what the player did since. [ownTrust] is how well this library did lately against it, from 0 to 1.
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L175-L614)
 *
 * @agent claude-opus-5-6
 */
internal class AnchoredMixture(
    private val mixture: Mixture,
    private val level: Level,
    private val player: Player,
    private val pos: Vec3,
    private val ownTrust: Double,
    private val isAtRest: Boolean,
) {
    private val height = player.bbHeight.toDouble()
    private val age = mixture.age.toDouble()
    private val anchors = List(mixture.modeCount.coerceAtLeast(0)) { pos.subtract(mixture.offsetAt(it, age)) }
    private val weights = weights()

    val isEmpty: Boolean get() = weights.isEmpty()

    /**
     * @agent gemini-4-neon
     */
    fun placesAfter(ticks: Double): List<Place> {
        if (weights.isEmpty()) {
            return emptyList()
        }
        val places = anchors.indices.map { mode ->
            Place(
                weight = weights[mode],
                feet = feetAt(mode, ticks),
                deviation = mixture.deviationAt(mode, ticks.coerceAtLeast(1.0)).scale(DOUBT),
                correlation = mixture.correlationAt(mode, ticks.coerceAtLeast(1.0)),
            ).amongBlocks()
        }
        val sum = places.sumOf { it.weight }
        if (!sum.isFinite() || sum <= 0.0) {
            return emptyList()
        }
        return places.map { it.weighed(1.0 / sum) }
    }

    private fun feetAt(mode: Int, ticks: Double): Vec3 = anchors[mode].add(mixture.offsetAt(mode, age + ticks))

    /**
     * Where a block is in the way the player stands on it when it is low, else it rarely gets there.
     */
    private fun Place.amongBlocks(): Place {
        val body = AABB.ofSize(feet.add(0.0, 0.5 * height, 0.0), 0.52, height - 0.1, 0.52)
        if (isFree(body)) {
            return this
        }
        val step = AABB.ofSize(feet.add(0.0, 0.33, 0.0), 0.32, 0.62, 0.32)
        val rise = level.getBlockCollisions(player, step).maxOfOrNull { it.max(Direction.Axis.Y) }?.minus(feet.y)
        return when {
            rise != null && rise in 0.0..0.62 && isFree(body.move(0.0, rise, 0.0)) -> risen(rise)
            isFree(body.move(0.0, 0.55, 0.0)) -> this
            else -> weighed(0.25)
        }
    }

    private fun isFree(box: AABB): Boolean = level.noBlockCollision(player, box)

    /**
     * How likely the [own] prediction is right about an arrow that flies for [ticks], against the mixture. It is good
     * at the next few ticks, at players who stand and at those who wade.
     */
    fun ownShare(ticks: Double, own: PlayerPrediction): Double {
        val kinematics = own.kinematics
        var share = when {
            ticks <= 4.5 -> 0.58
            ticks <= 10.0 -> 0.58 - 0.30 * (ticks - 4.5) / 5.5
            ticks <= 16.0 -> 0.28 - 0.08 * (ticks - 10.0) / 6.0
            else -> 0.20 - 0.04 * ((ticks - 16.0) / 8.0).coerceIn(0.0, 1.0)
        }
        if (own.isStanding) {
            share = maxOf(share, if (kinematics.stillTicks >= 10) 0.76 else 0.58)
        }
        if (kinematics.sample.isSlowed) {
            share = maxOf(share, 0.78)
        }
        if (ticks <= 7.0 && kinematics.opponentDistance < 4.5) {
            share = maxOf(share, 0.64)
        }
        if (age >= 2.0) {
            share = minOf(0.88, share + 0.12 * (age - 1.0))
        }
        val trust = (0.5 + 0.65 * (ownTrust - 0.5)).coerceIn(0.18, 0.82)
        val odds = share / (1.0 - share) * (trust / (1.0 - trust))
        return (odds / (1.0 + odds)).coerceIn(0.08, 0.90)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun weights(): DoubleArray {
        if (anchors.isEmpty()) {
            return DoubleArray(0)
        }
        val moved = pos.subtract(mixture.origin)
        val hasNews = mixture.age > 0 && (moved.lengthSqr() > 1.0E-6 || isAtRest)
        val weights = DoubleArray(anchors.size) {
            val weight = mixture.weight(it)
            if (!weight.isFinite() || weight < 0.0) {
                return DoubleArray(0)
            }
            weight * if (hasNews) fit(it, moved) else 1.0
        }
        val sum = weights.sum()
        if (!sum.isFinite() || sum <= 0.0) {
            return DoubleArray(0)
        }
        return DoubleArray(weights.size) { weights[it] / sum }
    }

    /**
     * How well [mode] told that the player has [moved] so far since.
     */
    private fun fit(mode: Int, moved: Vec3): Double {
        val off = moved.subtract(mixture.offsetAt(mode, age))
        val deviation = mixture.deviationAt(mode, age)
        val misfit = off.x * off.x / (deviation.x * deviation.x + 0.09) +
            off.y * off.y / (deviation.y * deviation.y + 0.09) +
            off.z * off.z / (deviation.z * deviation.z + 0.09)
        return exp((-0.5 * misfit).coerceAtLeast(-3.0))
    }

    companion object {
        /**
         * How much further off than it says a mode may be.
         */
        private const val DOUBT = 1.18

        /**
         * How far to trust the own prediction of a player, first, and a [Mixture], second.
         */
        fun trust() = Trust(
            prior = doubleArrayOf(0.5, 0.5),
            checks = listOf(
                Trust.Check(ticks = 4, deviation = 0.42, memory = 0.86),
                Trust.Check(ticks = 8, deviation = 0.78, memory = 0.86),
            ),
            benefitOfDoubt = 0.28,
            limits = 0.18..0.82,
        )
    }
}
