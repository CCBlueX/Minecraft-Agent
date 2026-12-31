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

import kotlin.math.sqrt

/**
 * One way a player may go on, how likely it is and how it differs from what it did so far.
 *
 * From LiquidBounce: [AutoBowMotionPredictor.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictor.kt#L52-L59)
 */
internal class Mode(
    val weight: Double,

    /**
     * How much it turns to where it looks.
     */
    val steering: Double,

    /**
     * How fast it slows down.
     */
    val decay: Double,

    /**
     * What it keeps of its speed each tick from the seventh on.
     */
    val lateDecay: Double = 1.0,

    /**
     * Ticks until it jumps, null when it does not.
     */
    val hopDelay: Int? = null,
) {
    companion object {
        /**
         * How many of the modes stay on the ground.
         */
        const val GROUND_MODES = 3

        /**
         * The modes to follow in [scene]. The first [GROUND_MODES] are always the same: it goes on as expected, it
         * slows down, it keeps its speed. [posterior] is how likely the player took each of them lately, when known.
         *
         * From LiquidBounce: [AutoBowMotionPredictor.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictor.kt#L227-L296)
         */
        fun of(scene: Scene, posterior: DoubleArray?): List<Mode> {
            val (expected, slowing, keeping) = groundWeights(scene, posterior)
            val hop = if (scene.hopWeight > 0.05) scene.hopWeight * 0.60 else 0.0
            val flat = 1.0 - hop
            val modes = ArrayList<Mode>(5)
            modes += Mode(weight = expected * flat, steering = 1.0, decay = 1.0)
            modes += if (scene.isSteadyRunner) {
                Mode(weight = slowing * flat, steering = 0.35, decay = 1.45)
            } else {
                Mode(weight = slowing * flat, steering = 0.35, decay = 1.60, lateDecay = 0.88)
            }
            modes += Mode(weight = keeping * flat, steering = 1.50, decay = 0.65)
            if (hop > 0.0) {
                if (scene.gait.isInMelee) {
                    modes += Mode(weight = hop * 0.55, steering = 1.0, decay = 0.95, hopDelay = 0)
                    modes += Mode(weight = hop * 0.45, steering = 1.0, decay = 0.98, hopDelay = 4)
                } else {
                    modes += Mode(weight = hop, steering = 1.0, decay = 0.90, hopDelay = 0)
                }
            }
            return modes
        }

        /**
         * How far to trust each of the ground modes for a player.
         */
        fun trust() = Trust(
            prior = doubleArrayOf(0.46, 0.24, 0.30),
            checks = listOf(
                Trust.Check(ticks = 4, deviation = 0.38, memory = 0.85),
                Trust.Check(ticks = 8, deviation = 0.72, memory = 0.88),
            ),
            benefitOfDoubt = 0.25,
        )

        /**
         * The geometric mean of what the scene speaks for and of the [posterior].
         */
        private fun groundWeights(scene: Scene, posterior: DoubleArray?): DoubleArray {
            val slowing = when {
                scene.isConfined -> 0.30
                scene.isOnIsland -> 0.26
                scene.isOnBridge -> 0.16
                scene.isSteadyRunner -> 0.14
                else -> 0.22
            }
            val keeping = when {
                scene.isConfined -> 0.22
                scene.isOnIsland -> 0.24
                scene.isOnBridge -> 0.36
                scene.isSteadyRunner -> 0.34
                else -> 0.28
            }
            val prior = doubleArrayOf(1.0 - slowing - keeping, slowing, keeping)
            if (posterior == null) {
                return prior
            }
            val fused = DoubleArray(GROUND_MODES) { sqrt(prior[it] * maxOf(posterior[it], 0.05)) }
            val sum = fused.sum()
            return DoubleArray(GROUND_MODES) { fused[it] / sum }
        }
    }
}
