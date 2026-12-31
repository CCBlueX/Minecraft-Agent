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
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.prediction.Trajectory
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.world.Mechanics
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Weighs the ways a player may go and finds the point most of them pass close by.
 *
 * From LiquidBounce: [AutoBowMotionBayes.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionBayes.kt#L30-L301)
 */
internal class MovingAimPoints(
    override val prediction: PlayerPrediction.Moving,
    height: Double,
    halfWidth: Double,
    eye: Vec3,
    mechanics: Mechanics,
) : AimPoints(height, halfWidth, mechanics) {

    private val scene = prediction.scene
    private val sample = prediction.kinematics.sample
    private val plane = plane(eye, prediction.kinematics.pos.add(0.0, middle, 0.0), mechanics)

    /**
     * How far the player goes across the way of the arrow, against along it.
     */
    private val sideways: Double
    private val lengthways: Double

    private val chances = DoubleArray(Trajectory.TICKS + 1)
    private val points: Trajectory

    private val pace = (scene.gait.speed / 0.24).coerceIn(0.35, 1.35)
    private val uncertainty = uncertainty(prediction)
    private val verticalUncertainty = prediction.kinematics.habits.let {
        if (!sample.onGround || it.jumps >= 1 || it.airShare > 0.15) 1.25 else 0.85
    }

    init {
        val velocity = scene.gait.velocity
        val speed = scene.gait.speed
        sideways = if (speed > 0.02) {
            abs(velocity.x * plane.across.x + velocity.z * plane.across.z) / speed
        } else {
            abs(plane.across.x)
        }
        lengthways = sqrt((1.0 - sideways * sideways).coerceAtLeast(0.0))
        val lift = lift()
        points = Trajectory.of { tick -> bestPoint(tick).add(0.0, lift * minOf(1.0, tick / 8.0), 0.0) }
    }

    override val isUpright: Boolean = sample.onGround && scene.gait.speed <= 0.05 && !scene.gait.isBridging &&
        !sample.isSneaking && !sample.isUsingItem

    /**
     * Who runs on the ground may jump any moment.
     */
    private fun lift(): Double {
        val isRunning = sample.onGround && scene.gait.speed > 0.015 && !scene.gait.isBridging
        val mayJump = isRunning && !sample.isSneaking && !sample.isUsingItem && !sample.isSlowed
        return if (mayJump) 0.16 * maxOf(0.25, 1.0 - 0.65 * scene.hopWeight) else 0.0
    }

    override fun positionAt(ticks: Double): Vec3 = points.positionAt(ticks)

    override fun hitChanceAt(ticks: Double): Double {
        val clamped = ticks.coerceIn(0.0, Trajectory.TICKS.toDouble())
        val tick = clamped.toInt().coerceAtMost(Trajectory.TICKS - 1)
        return chances[tick] + (chances[tick + 1] - chances[tick]) * (clamped - tick)
    }

    override fun hitChanceAt(feet: Vec3, ticks: Double): Double {
        val tick = ticks.roundToInt().coerceIn(0, Trajectory.TICKS)
        val silhouette = silhouetteAt(tick)
        var chance = 0.0
        prediction.trajectories.forEachIndexed { i, trajectory ->
            val offset = feet.subtract(trajectory.positionAt(tick))
            chance += prediction.weights[i] * silhouette.hitChance(offset.dot(plane.across), offset.dot(plane.up))
        }
        return chance
    }

    override fun deviationAt(ticks: Double): Deviation {
        val clamped = ticks.coerceIn(0.0, Trajectory.TICKS.toDouble())
        val along = (0.14 + 0.055 * clamped * pace) * uncertainty
        val aside = (0.14 + 0.024 * clamped * pace) * uncertainty
        return Deviation(
            across = hypot(along * sideways, aside * lengthways) + 0.008 * clamped,
            up = (0.20 + 0.026 * clamped) * verticalUncertainty + 0.008 * clamped,
        )
    }

    override fun visibleShare(ticks: Double, isVisible: (Vec3) -> Boolean): Double {
        val tick = ticks.roundToInt().coerceIn(0, Trajectory.TICKS)
        var share = 0.0
        prediction.trajectories.forEachIndexed { i, trajectory ->
            val weight = prediction.weights[i]
            if (weight >= 0.05 && isVisible(trajectory.positionAt(tick).add(0.0, minOf(1.15, height), 0.0))) {
                share += weight
            }
        }
        return share
    }

    private fun silhouetteAt(tick: Int): Silhouette {
        val margin = margin(tick.toDouble())
        val deviation = deviationAt(tick.toDouble())
        return Silhouette(
            halfWidth = halfWidth + margin,
            halfHeight = middle * plane.cosine + halfWidth * plane.sine + margin,
            deviationAcross = deviation.across,
            deviationUp = deviation.up,
        )
    }

    /**
     * Starts at the mean of all ways and moves twice to where an arrow from there would hit most of them.
     */
    private fun bestPoint(tick: Int): Vec3 {
        val weights = prediction.weights
        val mean = meanAt(tick)
        val silhouette = silhouetteAt(tick)
        val across = DoubleArray(weights.size)
        val up = DoubleArray(weights.size)
        prediction.trajectories.forEachIndexed { i, trajectory ->
            val offset = trajectory.positionAt(tick).subtract(mean)
            across[i] = offset.dot(plane.across)
            up[i] = offset.dot(plane.up)
        }
        var bestAcross = 0.0
        var bestUp = 0.0
        repeat(2) {
            var chance = 0.0
            var sumAcross = 0.0
            var sumUp = 0.0
            for (i in weights.indices) {
                val share = weights[i] * silhouette.hitChance(bestAcross - across[i], bestUp - up[i])
                chance += share
                sumAcross += share * across[i]
                sumUp += share * up[i]
            }
            if (chance > 1.0E-9) {
                bestAcross = sumAcross / chance
                bestUp = sumUp / chance
            }
        }
        chances[tick] = weights.indices.sumOf {
            weights[it] * silhouette.hitChance(bestAcross - across[it], bestUp - up[it])
        }
        return mean.fma(bestAcross, plane.across).fma(bestUp, plane.up)
    }

    private fun meanAt(tick: Int): Vec3 {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        prediction.trajectories.forEachIndexed { i, trajectory ->
            x += prediction.weights[i] * trajectory.xs[tick]
            y += prediction.weights[i] * trajectory.ys[tick]
            z += prediction.weights[i] * trajectory.zs[tick]
        }
        return Vec3(x, y, z)
    }

    private companion object {

        /**
         * The plane an arrow from [eye] at full draw crosses at [point].
         */
        fun plane(eye: Vec3, point: Vec3, mechanics: Mechanics): ImpactPlane {
            val offset = point.subtract(SimulatedArrow.startOf(eye, point.subtract(eye), mechanics))
            val ticks = (offset.length() / 2.75).coerceIn(1.0, Trajectory.TICKS.toDouble())
            val velocity = SimulatedArrow.velocityFor(offset, ticks)
            return ImpactPlane(SimulatedArrow.velocityAfter(ticks, velocity).normalize())
        }

        /**
         * How much less or more than usual the player keeps to what is expected of it.
         */
        fun uncertainty(prediction: PlayerPrediction.Moving): Double {
            val kinematics = prediction.kinematics
            val habits = kinematics.habits
            val scene = prediction.scene
            var uncertainty = when {
                scene.isOnBridge && habits.straightness > 0.90 && habits.reversals == 0 -> 0.72
                scene.isConfined || scene.isOnIsland -> 1.15
                else -> 1.0
            }
            if (kinematics.recentTurn > 22.0) {
                uncertainty *= 1.30
            }
            if (habits.reversals >= 2) {
                uncertainty *= 1.45
            } else if (habits.reversals == 1) {
                uncertainty *= 1.20
            }
            if (kinematics.isOtherClose) {
                uncertainty *= 1.25
            }
            if (kinematics.sample.isUsingItem && kinematics.sample.onGround) {
                uncertainty *= 0.80
            }
            return uncertainty
        }
    }
}
