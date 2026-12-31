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
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import kotlin.math.abs

/**
 * What a player with these [kinematics] does next.
 */
internal sealed interface PlayerPrediction {

    val kinematics: Kinematics

    /**
     * The ways it may go, each as likely as [weights] says at the same place.
     */
    val trajectories: List<Trajectory>
    val weights: DoubleArray

    /**
     * It stays where it is.
     */
    class Standing(override val kinematics: Kinematics) : PlayerPrediction {
        override val trajectories: List<Trajectory> = listOf(Trajectory.of { kinematics.pos })
        override val weights: DoubleArray = doubleArrayOf(1.0)
    }

    /**
     * It goes on in one of the [Mode]s its [scene] allows.
     */
    class Moving(
        override val kinematics: Kinematics,
        val scene: Scene,
        override val trajectories: List<Trajectory>,
        override val weights: DoubleArray,
    ) : PlayerPrediction

    companion object {
        /**
         * What [player] with [kinematics] does next in [level], seen from [watcher], the eyes of the one aiming at it.
         * Nobody knows the keys it presses, so this follows a few ways to go on and weighs them; [trust] is how likely
         * it took each of the ground modes lately, when known.
         *
         * From LiquidBounce: [AutoBowMotionPredictor.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictor.kt#L63-L117)
         */
        fun of(
            level: Level,
            player: Entity?,
            kinematics: Kinematics,
            watcher: Vec3,
            trust: DoubleArray? = null,
        ): PlayerPrediction {
            if (isStanding(kinematics)) {
                return Standing(kinematics)
            }
            val ground = Ground(level, player)
            val scene = Scene.of(kinematics, Gait.of(kinematics, watcher), ground)
            val modes = Mode.of(scene, trust)
            return Moving(
                kinematics = kinematics,
                scene = scene,
                trajectories = modes.map { Rollout(ground, kinematics, scene, it).run() },
                weights = DoubleArray(modes.size) { modes[it].weight },
            )
        }

        private fun isStanding(kinematics: Kinematics): Boolean {
            val velocity = kinematics.velocity
            val isOnFeet = kinematics.sample.onGround ||
                kinematics.habits.recentRise < 0.12 && kinematics.habits.ticks >= 6
            return velocity.horizontal < (if (velocity.staleTicks == 2) 0.015 else 0.028) &&
                isOnFeet &&
                abs(velocity.y) < 0.04 &&
                kinematics.nearestOtherDistance >= 4.5
        }
    }
}
