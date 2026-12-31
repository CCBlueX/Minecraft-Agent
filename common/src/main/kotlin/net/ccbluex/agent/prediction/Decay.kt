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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow

/**
 * How the velocity a player has now fades: a [slowShare] of it by [slow] a tick, the rest by [fast]. A player who runs
 * on keeps most of it, one who dodges loses it soon.
 *
 * From LiquidBounce: [AutoBowMotionDecay.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionDecay.kt#L28-L201)
 */
internal class Decay(
    /**
     * What is left of all of it a tick, on average.
     */
    val perTick: Double,
    val slow: Double,
    val slowShare: Double,

    /**
     * The velocity that fades slowly, evened out over the last ticks for one that runs straight.
     */
    val velocity: Vec3,
) {
    val fast: Double get() = FAST

    companion object {
        private val FAST = exp(-1.0 / 5.0)

        fun of(kinematics: Kinematics, gait: Gait): Decay {
            val habits = kinematics.habits
            val average = habits.averageVelocity
            val straightness = habits.straightness
            val kept = keptOverTicks(kinematics, gait)
            val perTick = decayPerTick(kept)
            val isEven = gait.alignment > 0.65 && straightness > 0.75 &&
                hypot(average.x, average.z) > 0.04 && !gait.isInMelee
            val slow = maxOf(exp(-1.0 / 36.0), perTick)
            val keptFast = meanOverTicks(FAST)
            val keptSlow = meanOverTicks(slow)
            var slowShare = ((kept - keptFast) / maxOf(1.0E-6, keptSlow - keptFast)).coerceIn(0.0, 1.0)
            if (straightness > 0.92 && gait.alignment > 0.80 && habits.reversals == 0 && !gait.isInMelee) {
                slowShare = maxOf(slowShare, minOf(0.98, 0.60 + 0.36 * straightness * straightness))
            } else if (habits.reversals >= 2 || straightness < 0.65) {
                slowShare *= 0.45
            }
            return Decay(
                perTick = perTick,
                slow = slow,
                slowShare = slowShare,
                velocity = Vec3(
                    if (isEven) 0.72 * gait.velocity.x + 0.28 * average.x else gait.velocity.x,
                    0.0,
                    if (isEven) 0.72 * gait.velocity.z + 0.28 * average.z else gait.velocity.z,
                ),
            )
        }

        /**
         * The share of a straight run at the present velocity a player covers in [Persistence.TICKS], as expected from
         * its [gait] and from how it kept going before.
         */
        private fun keptOverTicks(kinematics: Kinematics, gait: Gait): Double {
            val ticks = lifetime(kinematics, gait)
            val expected = (ticks / Persistence.TICKS) * (1.0 - exp(-Persistence.TICKS / ticks))
            val isTurningBack = gait.alignment < -0.35 && !gait.isBridging &&
                !kinematics.sample.isSneaking && !gait.isDuelStrafing
            if (isTurningBack) {
                return expected.coerceIn(0.18, 1.04)
            }
            val straight = 0.25 * Persistence.TICKS
            val weight = 16.0 * straight * straight
            val persistence = kinematics.habits.persistence
            return ((persistence.kept + expected * weight) / (persistence.expected + weight)).coerceIn(0.18, 1.04)
        }

        /**
         * Ticks until about a third of the present velocity is left.
         */
        private fun lifetime(kinematics: Kinematics, gait: Gait): Double {
            val habits = kinematics.habits
            var ticks = lifetimeByGait(kinematics.sample, gait)
            if (kinematics.recentTurn > 20.0) {
                val turn = maxOf(0.35, 1.0 - (kinematics.recentTurn - 20.0) / 80.0)
                ticks = minOf(ticks, 11.0 / maxOf(0.4, turn))
            }
            if (habits.reversals >= 2) {
                ticks = minOf(ticks, 4.5)
            } else if (habits.reversals == 1) {
                ticks *= 0.72
            }
            val isInMelee = kinematics.nearestOtherDistance < 5.5
            if (isInMelee) {
                ticks = minOf(ticks, 9.0)
            }
            if (isRunningStraight(kinematics, gait, isInMelee)) {
                ticks = maxOf(ticks, 55.0)
            } else if (habits.straightness < 0.70) {
                ticks = minOf(ticks, 7.5)
            }
            if (kinematics.sample.onGround && kinematics.velocity.speedRatio < 0.62 && !gait.isSpeedBridging) {
                ticks = minOf(ticks, 6.5)
            }
            return ticks
        }

        private fun lifetimeByGait(sample: Sample, gait: Gait): Double = when {
            sample.isSlowed -> 8.0
            sample.isUsingItem && sample.onGround -> 5.0
            gait.isSpeedBridging -> 20.0
            sample.isSneaking -> if (gait.alignment < -0.3) 10.0 else 7.0
            gait.alignment < -0.35 -> if (gait.isDuelStrafing) 8.0 else 2.5
            abs(gait.alignment) <= 0.35 -> if (gait.isDuelStrafing) 5.5 else 4.0
            gait.alignment > 0.75 -> 36.0
            else -> 16.0
        }

        private fun isRunningStraight(kinematics: Kinematics, gait: Gait, isInMelee: Boolean): Boolean =
            kinematics.habits.straightness > 0.94 &&
                gait.alignment > 0.80 &&
                kinematics.habits.reversals == 0 &&
                kinematics.recentTurn < 14.0 &&
                !isInMelee &&
                !kinematics.sample.isSlowed

        /**
         * The decay a tick that leaves [kept] of a straight run over [Persistence.TICKS].
         */
        private fun decayPerTick(kept: Double): Double {
            if (kept >= 0.965) {
                return 0.997
            }
            var low = 0.62
            var high = 0.998
            repeat(8) {
                val middle = 0.5 * (low + high)
                if (meanOverTicks(middle) < kept) {
                    low = middle
                } else {
                    high = middle
                }
            }
            return 0.5 * (low + high)
        }

        private fun meanOverTicks(decay: Double): Double =
            (1.0 - decay.pow(Persistence.TICKS)) / (Persistence.TICKS * (1.0 - decay))
    }
}
