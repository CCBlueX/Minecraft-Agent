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
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.prediction.Trajectory
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.world.Mechanics
import kotlin.math.abs

/**
 * Where an arrow most likely hits a player of this [height] and [halfWidth], for every tick it may arrive in, by what
 * the player is expected to do. All points are at the feet. Arrows hit as [mechanics] says.
 *
 * From LiquidBounce: [AutoBowPredictedPath.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPredictedPath.kt#L57-L182)
 */
internal sealed class AimPoints(
    val height: Double,
    protected val halfWidth: Double,
    private val mechanics: Mechanics,
) {

    abstract val prediction: PlayerPrediction

    /**
     * It stands or hardly moves, upright and with free hands.
     */
    abstract val isUpright: Boolean

    /**
     * The height of the middle of its body.
     */
    val middle: Double get() = height / 2.0

    abstract fun positionAt(ticks: Double): Vec3

    /**
     * How likely an arrow at [positionAt] hits.
     */
    abstract fun hitChanceAt(ticks: Double): Double

    /**
     * How likely an arrow at [feet] hits.
     */
    abstract fun hitChanceAt(feet: Vec3, ticks: Double): Double

    /**
     * How far off the player may be from where it is expected.
     */
    abstract fun deviationAt(ticks: Double): Deviation

    /**
     * How likely it goes where it [isVisible].
     */
    abstract fun visibleShare(ticks: Double, isVisible: (Vec3) -> Boolean): Double

    /**
     * How much bigger than its box the player is to an arrow that arrives after [ticks], counted a tick late to be on
     * the safe side.
     */
    protected fun margin(ticks: Double): Double = SimulatedArrow.margin(ticks - 1.0, mechanics)

    companion object {
        /**
         * Points on [prediction] of a player [height] blocks tall, for a shooter whose eyes are at [eye].
         */
        fun of(
            prediction: PlayerPrediction,
            height: Double,
            halfWidth: Double,
            eye: Vec3,
            mechanics: Mechanics,
        ): AimPoints = when (prediction) {
            is PlayerPrediction.Standing -> StandingAimPoints(prediction, height, halfWidth, mechanics)
            is PlayerPrediction.Moving -> MovingAimPoints(prediction, height, halfWidth, eye, mechanics)
        }
    }
}

/**
 * Blocks across the way of an arrow and along its height.
 */
internal class Deviation(val across: Double, val up: Double)

/**
 * From LiquidBounce: [AutoBowMotionBayes.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionBayes.kt#L190-L210)
 */
internal class StandingAimPoints(
    override val prediction: PlayerPrediction.Standing,
    height: Double,
    halfWidth: Double,
    mechanics: Mechanics,
) : AimPoints(height, halfWidth, mechanics) {

    private val pos = prediction.kinematics.pos

    /**
     * Who has stood for long rarely moves off within the next ticks.
     */
    private val drift = when {
        prediction.kinematics.habits.stillTicks >= 24 -> 0.013
        prediction.kinematics.habits.stillTicks >= 10 -> 0.017
        else -> 0.023
    }

    override val isUpright: Boolean = prediction.kinematics.sample.let { !it.isSneaking && !it.isUsingItem }

    override fun positionAt(ticks: Double): Vec3 = pos

    override fun hitChanceAt(ticks: Double): Double = 0.92

    override fun hitChanceAt(feet: Vec3, ticks: Double): Double {
        val deviation = deviationAt(ticks)
        val margin = margin(ticks)
        return Silhouette(halfWidth + margin, middle + margin, deviation.across, deviation.up)
            .hitChance(across = feet.horizontalDistanceTo(pos), up = abs(feet.y - pos.y))
    }

    override fun deviationAt(ticks: Double): Deviation {
        val clamped = ticks.coerceIn(0.0, Trajectory.TICKS.toDouble())
        return Deviation(across = 0.13 + drift * clamped, up = 0.18 + 0.018 * clamped)
    }

    override fun visibleShare(ticks: Double, isVisible: (Vec3) -> Boolean): Double = 1.0
}
