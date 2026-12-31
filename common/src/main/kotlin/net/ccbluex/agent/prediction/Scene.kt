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

import kotlin.math.hypot

/**
 * What decides how a player moves on: its [gait], the ground around it, whom it fights and what it tends to do.
 *
 * From LiquidBounce: [AutoBowMotionPredictor.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictor.kt#L31-L50)
 */
@Suppress("LongParameterList")
internal class Scene(
    val gait: Gait,
    val decay: Decay,

    /**
     * On a way so narrow that there is little ground around.
     */
    val isOnBridge: Boolean,

    /**
     * With ground on almost every side.
     */
    val isOnIsland: Boolean,

    /**
     * It has stayed around one spot for a while.
     */
    val isConfined: Boolean,

    /**
     * It goes back and forth to be hard to hit.
     */
    val isDodging: Boolean,
    val isSteadyRunner: Boolean,

    /**
     * It goes after the nearest other player.
     */
    val isChasing: Boolean,
    val isSprintJumping: Boolean,

    /**
     * It falls with no ground close below.
     */
    val isFallingDeep: Boolean,

    /**
     * The speed it is still gaining, 0 when it is not.
     */
    val topSpeed: Double,

    /**
     * Blocks a tick it builds itself up.
     */
    val climbRate: Double,

    /**
     * How likely it jumps on the way.
     */
    val hopWeight: Double,
) {
    companion object {
        /**
         * From LiquidBounce: [AutoBowMotionPredictor.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictor.kt#L140-L189)
         */
        fun of(kinematics: Kinematics, gait: Gait, ground: Ground): Scene {
            val sample = kinematics.sample
            val habits = kinematics.habits
            val pos = kinematics.pos
            val openness = ground.openness(pos.x, pos.y, pos.z)
            val isOnIsland = openness >= 18
            val isConfined = habits.confinement < 2.8 && !gait.isSpeedBridging
            return Scene(
                gait = gait,
                decay = Decay.of(kinematics, gait),
                isOnBridge = openness <= 9,
                isOnIsland = isOnIsland,
                isConfined = isConfined,
                isDodging = habits.reversals >= 2 && habits.straightness < 0.58 && !gait.isSpeedBridging,
                isSteadyRunner = habits.straightness > 0.96 && habits.reversals == 0 &&
                    kinematics.recentTurn < 10.0 && !isConfined && !isOnIsland,
                isChasing = isChasing(kinematics, gait),
                isSprintJumping = sample.isSprinting && gait.alignment > 0.72 && habits.straightness > 0.85 &&
                    !gait.isInMelee && (habits.jumps >= 1 || !sample.onGround),
                isFallingDeep = !sample.onGround && kinematics.velocity.y < -0.32 &&
                    ground.floorBelow(x = pos.x, y = pos.y, z = pos.z, maxDrop = 3.5, maxRise = 0.2) == null,
                topSpeed = topSpeed(kinematics, gait),
                climbRate = habits.averageVelocity.y.takeIf { it > 0.045 }?.coerceAtMost(0.18) ?: 0.0,
                hopWeight = hopWeight(kinematics, gait),
            )
        }

        /**
         * From LiquidBounce: [AutoBowMotionPredictor.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictor.kt#L216-L225)
         */
        private fun isChasing(kinematics: Kinematics, gait: Gait): Boolean {
            val other = kinematics.nearestOther ?: return false
            if (other.distance !in 1.2..5.5 || gait.speed < 0.06) {
                return false
            }
            val look = Gait.look(kinematics.sample)
            val dx = other.pos.x - kinematics.pos.x
            val dz = other.pos.z - kinematics.pos.z
            val distance = hypot(dx, dz)
            return distance > 1.0 && (dx * look.x + dz * look.z) / distance > 0.38
        }

        /**
         * From LiquidBounce: [AutoBowMotionDecay.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionDecay.kt#L78-L91)
         */
        private fun topSpeed(kinematics: Kinematics, gait: Gait): Double {
            val sample = kinematics.sample
            val isAccelerating = sample.onGround &&
                !sample.isSneaking &&
                !sample.isUsingItem &&
                !sample.isSlowed &&
                gait.alignment > 0.75 &&
                kinematics.velocity.acceleration > 1.15 &&
                gait.speed in 0.06..0.25
            return when {
                !isAccelerating -> 0.0
                sample.isSprinting -> 0.28
                else -> 0.215
            }
        }

        /**
         * From LiquidBounce: [AutoBowMotionDecay.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionDecay.kt#L93-L120)
         */
        private fun hopWeight(kinematics: Kinematics, gait: Gait): Double {
            val sample = kinematics.sample
            val habits = kinematics.habits
            if (gait.isBridging || sample.isSneaking || sample.isSlowed || kinematics.isHurt) {
                return 0.0
            }
            if (sample.isUsingItem && sample.onGround) {
                return 0.0
            }
            val weight = when {
                habits.jumps >= 2 && gait.speed > 0.10 -> 0.78
                !sample.onGround && gait.speed > 0.10 -> 0.65
                habits.jumps == 1 && gait.speed > 0.12 -> 0.55
                habits.airShare > 0.12 -> minOf(0.82, 0.25 + 0.95 * habits.airShare)
                gait.isInMelee -> 0.65
                sample.isSprinting && gait.speed > 0.22 && gait.alignment > 0.75 && habits.ticks >= 20 &&
                    habits.airShare > 0.0 -> 0.30
                else -> 0.0
            }
            return if (gait.isInMelee) maxOf(weight, 0.68) else weight
        }
    }
}
