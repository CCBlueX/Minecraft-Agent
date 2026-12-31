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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * How a player gets along right now, by its velocity and the way it looks.
 *
 * From LiquidBounce: [AutoBowMotionPredictor.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictor.kt#L140-L214)
 */
internal class Gait(
    val velocity: Vec3,

    /**
     * How far it looks the way it goes: 1 straight ahead, 0 to the side, -1 backwards.
     */
    val alignment: Double,

    /**
     * Building a bridge backwards while looking down, without sneaking all the way.
     */
    val isSpeedBridging: Boolean,
    val isBridging: Boolean,
    val isInMelee: Boolean,

    /**
     * Going sideways while it faces the one who watches it from afar, as in a duel with bows.
     */
    val isDuelStrafing: Boolean,
) {
    val speed: Double = hypot(velocity.x, velocity.z)

    companion object {
        fun of(kinematics: Kinematics, watcher: Vec3): Gait {
            val sample = kinematics.sample
            val velocity = kinematics.velocity
            val look = look(sample)
            val speed = velocity.horizontal
            val alignment = if (speed > 0.02) (velocity.x * look.x + velocity.z * look.z) / speed else 1.0
            val isSpeedBridging = sample.xRot > 48f && alignment < -0.35 && speed > 0.03
            val steady = if (isSpeedBridging) steadyVelocity(kinematics) else Vec3(velocity.x, 0.0, velocity.z)
            return Gait(
                velocity = steady,
                alignment = alignment,
                isSpeedBridging = isSpeedBridging,
                isBridging = (sample.isSneaking || kinematics.isBuilding || isSpeedBridging) && alignment < -0.25,
                isInMelee = kinematics.nearestOtherDistance < 6.0,
                isDuelStrafing = isDuelStrafing(kinematics, watcher, look, hypot(steady.x, steady.z)),
            )
        }

        /**
         * The way a player looks, without a height.
         */
        fun look(sample: Sample): Vec3 {
            val yaw = Math.toRadians(sample.yRot.toDouble())
            return Vec3(-sin(yaw), 0.0, cos(yaw))
        }

        /**
         * Evened out over the stops a bridge is built with.
         */
        private fun steadyVelocity(kinematics: Kinematics): Vec3 {
            val velocity = kinematics.velocity
            val average = kinematics.habits.averageVelocity
            if (hypot(average.x, average.z) <= 0.04) {
                return Vec3(velocity.x, 0.0, velocity.z)
            }
            return Vec3(0.45 * velocity.x + 0.55 * average.x, 0.0, 0.45 * velocity.z + 0.55 * average.z)
        }

        private fun isDuelStrafing(kinematics: Kinematics, watcher: Vec3, look: Vec3, speed: Double): Boolean {
            if (!kinematics.sample.onGround || kinematics.isHurt || kinematics.nearestOtherDistance < 6.0 ||
                speed > 0.22 || kinematics.habits.reversals > 0
            ) {
                return false
            }
            val dx = watcher.x - kinematics.pos.x
            val dz = watcher.z - kinematics.pos.z
            val distance = hypot(dx, dz)
            return distance >= 18.0 && (dx * look.x + dz * look.z) / distance > 0.70
        }
    }
}
