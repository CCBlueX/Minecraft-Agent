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
package net.ccbluex.agent.skills.shoot.learned

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.prediction.Trust
import net.ccbluex.agent.skills.shoot.LearnedMotion
import net.ccbluex.agent.skills.shoot.PathOutlook
import kotlin.math.exp

/**
 * The ways of a [motion], each moved so that it leads through [pos], where the player is now, and as likely as it told
 * what the player did since.
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L485-L524)
 */
internal class Ways(
    private val motion: LearnedMotion,
    val pos: Vec3,

    /**
     * How tall the player is.
     */
    val height: Double,

    /**
     * Ticks from [pos] until the arrow leaves.
     */
    val lead: Double,

    /**
     * What the player does by this library's own prediction, when it has one.
     */
    val own: PathOutlook?,

    /**
     * How well that did lately against [motion]: 1 much better, 0 much worse.
     */
    val ownTrust: Double,
) {
    val size: Int get() = motion.ways.size
    val age: Double get() = motion.age.toDouble()

    private val anchors = motion.ways.map { pos.subtract(it.offsetAt(age)) }
    private val weights = weights()

    fun weight(way: Int): Double = weights[way]

    /**
     * Where the player stands on [way] once the arrow has flown for [ticks].
     */
    fun feetAt(way: Int, ticks: Double): Vec3 = anchors[way].add(motion.ways[way].offsetAt(age + lead + ticks))

    fun spreadAt(way: Int, ticks: Double): LearnedMotion.Spread =
        motion.ways[way].spreadAt((lead + ticks).coerceAtLeast(1.0))

    /**
     * How likely [own] is right about an arrow that flies for [ticks], against [motion]. It is good at the next few
     * ticks, at players who stand and at those who wade.
     *
     * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L526-L564)
     */
    fun ownShare(ticks: Double): Double {
        val kinematics = own?.path?.prediction?.kinematics ?: return 0.0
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
        val weights = DoubleArray(size) { motion.ways[it].weight }
        val moved = pos.subtract(motion.origin)
        if (motion.age == 0 || moved.lengthSqr() <= 1.0E-6 && !isAtRest()) {
            return weights
        }
        for ((i, way) in motion.ways.withIndex()) {
            val off = moved.subtract(way.offsetAt(age))
            val spread = way.spreadAt(age)
            val misfit = off.x * off.x / (spread.x * spread.x + 0.09) +
                off.y * off.y / (spread.y * spread.y + 0.09) +
                off.z * off.z / (spread.z * spread.z + 0.09)
            weights[i] *= exp((-0.5 * misfit).coerceAtLeast(-3.0))
        }
        val sum = weights.sum()
        return DoubleArray(size) { weights[it] / sum }
    }

    /**
     * Whether it did not move for so long that the server would have told.
     */
    private fun isAtRest(): Boolean = own != null && own.path.prediction.kinematics.velocity.stale >= 4

    companion object {
        /**
         * How far to trust the own prediction of a player, first, and a [LearnedMotion], second.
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
