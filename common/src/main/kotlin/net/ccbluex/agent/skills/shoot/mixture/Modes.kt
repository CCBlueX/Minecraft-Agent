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

package net.ccbluex.agent.skills.shoot.mixture

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Trust
import net.ccbluex.agent.skills.shoot.OwnOdds
import kotlin.math.exp

/**
 * The modes of a [mixture], each moved so that it leads through [pos], where the player is now, and as likely as it
 * told what the player did since.
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L485-L524)
 */
internal class Modes(
    private val mixture: Mixture,
    val pos: Vec3,

    /**
     * How tall the player is.
     */
    val height: Double,

    /**
     * Ticks from [pos] until the arrow leaves.
     */
    private val lead: Double,

    /**
     * What the player does by this library's own prediction, when it has one.
     */
    val own: OwnOdds?,

    /**
     * How well that did lately against [mixture]: 1 much better, 0 much worse.
     */
    private val ownTrust: Double,
) {
    val size: Int get() = mixture.modes
    val age: Double get() = mixture.age.toDouble()

    private val anchors = List(size) { pos.subtract(mixture.offsetAt(it, age)) }
    private val weights = weights()

    fun weight(mode: Int): Double = weights[mode]

    /**
     * Where the player stands in [mode] once the arrow has flown for [ticks].
     */
    fun feetAt(mode: Int, ticks: Double): Vec3 = anchors[mode].add(mixture.offsetAt(mode, age + lead + ticks))

    fun spreadAt(mode: Int, ticks: Double): Spread {
        val ahead = (lead + ticks).coerceAtLeast(1.0)
        return Spread(mixture.deviationAt(mode, ahead), mixture.correlationAt(mode, ahead))
    }

    /**
     * How likely [own] is right about an arrow that flies for [ticks], against [mixture]. It is good at the next few
     * ticks, at players who stand and at those who wade.
     *
     * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L526-L564)
     */
    fun ownShare(ticks: Double): Double {
        val kinematics = own?.points?.prediction?.kinematics ?: return 0.0
        var share = when {
            ticks <= 4.5 -> 0.58
            ticks <= 10.0 -> 0.58 - 0.30 * (ticks - 4.5) / 5.5
            ticks <= 16.0 -> 0.28 - 0.08 * (ticks - 10.0) / 6.0
            else -> 0.20 - 0.04 * ((ticks - 16.0) / 8.0).coerceIn(0.0, 1.0)
        }
        if (own.isStanding) {
            share = maxOf(share, if (kinematics.habits.stillTicks >= 10) 0.76 else 0.58)
        }
        if (kinematics.sample.isSlowed) {
            share = maxOf(share, 0.78)
        }
        if (ticks <= 7.0 && kinematics.nearestOtherDistance < 4.5) {
            share = maxOf(share, 0.64)
        }
        if (ticks <= 7.0 && kinematics.habits.reversals >= 2) {
            share = maxOf(share, 0.65)
        }
        if (age >= 2.0) {
            share = minOf(0.88, share + 0.12 * (age - 1.0))
        }
        val trust = (0.5 + 0.65 * (ownTrust - 0.5)).coerceIn(0.18, 0.82)
        val odds = share / (1.0 - share) * (trust / (1.0 - trust))
        return (odds / (1.0 + odds)).coerceIn(0.08, 0.90)
    }

    private fun weights(): DoubleArray {
        val moved = pos.subtract(mixture.origin)
        val hasNews = mixture.age > 0 && (moved.lengthSqr() > 1.0E-6 || isAtRest())
        val weights = DoubleArray(size) { mixture.weight(it) * if (hasNews) fit(it, moved) else 1.0 }
        val sum = weights.sum()
        return DoubleArray(size) { weights[it] / sum }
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

    /**
     * Whether it did not move for so long that the server would have told.
     */
    private fun isAtRest(): Boolean = own != null && own.points.prediction.kinematics.velocity.staleTicks >= 4

    companion object {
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

/**
 * How far off the player may be from where a mode has it: the [deviation] along each axis, and how much x and z go
 * together, from -1 to 1.
 */
internal class Spread(private val deviation: Vec3, private val correlation: Double) {

    /**
     * How far it spreads along the unit vector [direction], as a variance.
     *
     * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L427-L443)
     */
    fun varianceAlong(direction: Vec3): Double {
        val alongX = direction.x * deviation.x.coerceAtLeast(0.05)
        val alongY = direction.y * deviation.y.coerceAtLeast(0.05)
        val alongZ = direction.z * deviation.z.coerceAtLeast(0.05)
        return alongX * alongX + alongY * alongY + alongZ * alongZ +
            2.0 * alongX * alongZ * correlation.coerceIn(-0.98, 0.98)
    }
}
