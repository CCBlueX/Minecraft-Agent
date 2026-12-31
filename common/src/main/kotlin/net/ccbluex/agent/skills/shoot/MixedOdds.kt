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
import net.ccbluex.agent.simulation.SimulatedArrow
import kotlin.math.sqrt

/**
 * Goes by a [mixture] and by this library's own prediction alike: the player is where a mode or that one leads, as far
 * as the blocks there allow, once the arrow of [launch] has flown for [ticks].
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L175-L614)
 */
internal class MixedOdds(private val mixture: AnchoredMixture, private val launch: Launch, val ticks: Double) : Odds {

    private val weights = DoubleArray(mixture.modeCount) { mixture.weight(it) }

    /**
     * How much higher than each mode has it the player is, because it stands on a block there.
     */
    private val rises = DoubleArray(mixture.modeCount)
    private val ownShare = mixture.ownShare(ticks)

    init {
        for (mode in weights.indices) {
            meetBlocks(mode)
        }
        val sum = weights.sum()
        for (mode in weights.indices) {
            weights[mode] /= sum
        }
    }

    override val pos: Vec3 get() = mixture.pos
    override val isStanding: Boolean get() = mixture.own?.isStanding == true
    override val hasMixture: Boolean get() = true

    /**
     * The middle of the body in each mode.
     */
    val middles: List<Vec3> = weights.indices.map { middleAt(it, ticks) }

    /**
     * Where that is on average.
     */
    val mean: Vec3 = middles.foldIndexed(Vec3.ZERO) { mode, sum, middle -> sum.add(middle.scale(weights[mode])) }

    /**
     * The point closest to all of them, which one far off hardly moves.
     */
    val median: Vec3 = median()

    /**
     * Where the own prediction has the middle of the body, null without one.
     */
    val own: Vec3? = mixture.own?.let { it.points.positionAt(it.lead + ticks).add(0.0, ownMiddle, 0.0) }

    /**
     * The modes from the most likely to the least.
     */
    val mostLikely: List<Int> = weights.indices.sortedByDescending { weights[it] }

    /**
     * An upright player is aimed at a little above the middle.
     */
    private val ownMiddle: Double
        get() = mixture.height * 0.5 + if (isStanding && mixture.own?.points?.isUpright == true) 0.08 else 0.0

    /**
     * The middle of the body in [mode] once the arrow has flown for [ticks].
     */
    fun middleAt(mode: Int, ticks: Double): Vec3 =
        mixture.feetAt(mode, ticks).add(0.0, rises[mode] + mixture.height * 0.5, 0.0)

    /**
     * The point that an arrow which comes in along [impact] hits most likely through.
     */
    fun bestPoint(impact: Vec3): Vec3 {
        val plane = ImpactPlane(impact)
        return hitMap(plane, ticks, doubt = 1.18, extraVariance = 0.015 * mixture.age * mixture.age)
            .mixedWith(ownHitMap(plane, ticks), ownShare)
            .bestPoint(listOfNotNull(median, mean, own) + mostLikely.take(4).map { middles[it] })
    }

    /**
     * How likely an arrow hits that comes in at [point] along [impact] after [ticks].
     */
    fun hitChance(point: Vec3, impact: Vec3, ticks: Double): Double {
        val plane = ImpactPlane(impact)
        return hitMap(plane, ticks, doubt = 1.18).mixedWith(ownHitMap(plane, ticks), ownShare).hitChance(point)
    }

    /**
     * As [hitChance], but with more doubt, above all about a player [distance] blocks away.
     */
    fun cautiousHitChance(point: Vec3, impact: Vec3, ticks: Double, distance: Double): Double {
        val plane = ImpactPlane(impact)
        val hitMap = hitMap(plane, ticks, doubt = 1.25)
        val ownHitMap = ownHitMap(plane, ticks)
        val chance = hitMap.mixedWith(ownHitMap, ownShare).hitChance(point)
        return if (mixture.own != null && distance >= 35.0) {
            minOf(chance, hitMap.mixedWith(ownHitMap, 0.45).hitChance(point))
        } else {
            chance
        }
    }

    override fun hitChance(launch: Launch, flight: Flight): Double = cautiousHitChance(
        point = launch.arrivalOf(flight),
        impact = launch.impactOf(flight),
        ticks = flight.ticks,
        distance = launch.eye.distanceTo(pos),
    )

    override fun visibleShare(launch: Launch, flight: Flight): Double {
        val chest = minOf(1.15, mixture.height) - mixture.height * 0.5
        val visible = weights.indices.sumOf { mode ->
            weights[mode].takeIf { it >= 0.05 && launch.isVisible(middles[mode].add(0.0, chest, 0.0)) } ?: 0.0
        }
        val own = mixture.own ?: return visible
        val ownVisible = own.points.visibleShare(own.lead + ticks) { launch.isVisible(it) }
        return (1.0 - ownShare) * visible + ownShare * ownVisible
    }

    /**
     * Where a block is in the way of [mode], the player stands on it when it is low, else it rarely gets there.
     */
    private fun meetBlocks(mode: Int) {
        val feet = mixture.feetAt(mode, ticks)
        val body = body(feet, bottom = 0.05, width = 0.52)
        if (isFree(body)) {
            if (ticks >= 6.0 && !isFree(body(mixture.feetAt(mode, ticks * 0.5), bottom = 0.65, width = 0.52))) {
                weights[mode] *= 0.40
            }
            return
        }
        val step = AABB.ofSize(feet.add(0.0, 0.33, 0.0), 0.32, 0.62, 0.32)
        val rise = launch.level.getBlockCollisions(launch.shooter, step)
            .maxOfOrNull { it.max(Direction.Axis.Y) }
            ?.minus(feet.y)
        if (rise != null && rise in 0.0..0.62 && isFree(body.move(0.0, rise, 0.0))) {
            rises[mode] = rise
        } else if (!isFree(body.move(0.0, 0.55, 0.0))) {
            weights[mode] *= 0.25
        }
    }

    private fun body(feet: Vec3, bottom: Double, width: Double): AABB {
        val top = mixture.height - 0.05
        return AABB.ofSize(feet.add(0.0, (bottom + top) * 0.5, 0.0), width, top - bottom, width)
    }

    private fun isFree(box: AABB): Boolean = launch.level.noBlockCollision(launch.shooter, box)

    private fun median(): Vec3 {
        var median = mean
        repeat(6) {
            var next = Vec3.ZERO
            var sum = 0.0
            for (mode in weights.indices) {
                val off = middles[mode].subtract(median).multiply(1.0, 0.5, 1.0)
                val pull = weights[mode] / sqrt(off.lengthSqr() + 0.36)
                next = next.add(middles[mode].scale(pull))
                sum += pull
            }
            median = next.scale(1.0 / sum)
        }
        return median
    }

    private fun hitMap(
        plane: ImpactPlane,
        ticks: Double,
        doubt: Double,
        extraVariance: Double = 0.0,
    ): HitMap {
        val arrowSpread = launch.spreadAt(ticks)
        val variance = arrowSpread * arrowSpread + extraVariance
        return HitMap(
            plane,
            weights.indices.map { mode ->
                val covariance = mixture.covarianceAt(mode, ticks)
                val deviation = Deviation(
                    across = sqrt(covariance.varianceAlong(plane.across) * doubt * doubt + variance),
                    up = sqrt(covariance.varianceAlong(plane.up) * doubt * doubt + variance),
                )
                place(
                    plane = plane,
                    ticks = ticks,
                    weight = weights[mode],
                    middle = middleAt(mode, ticks),
                    deviation = deviation,
                )
            },
        )
    }

    private fun ownHitMap(plane: ImpactPlane, ticks: Double): HitMap {
        val own = mixture.own ?: return HitMap(plane, emptyList())
        val prediction = own.points.prediction
        val deviation = own.points.deviationAt(own.lead + ticks)
        return HitMap(
            plane,
            prediction.trajectories.mapIndexed { i, trajectory ->
                place(
                    plane = plane,
                    ticks = ticks,
                    weight = prediction.weights[i],
                    middle = trajectory.positionAt(own.lead + ticks).add(0.0, ownMiddle, 0.0),
                    deviation = deviation,
                )
            },
        )
    }

    private fun place(
        plane: ImpactPlane,
        ticks: Double,
        weight: Double,
        middle: Vec3,
        deviation: Deviation,
    ): HitMap.Place {
        val margin = SimulatedArrow.margin(ticks, launch.level.mechanics)
        val halfWidth = mixture.halfWidth + 0.85 * margin
        return HitMap.Place(
            weight = weight,
            across = middle.dot(plane.across),
            up = middle.dot(plane.up),
            deep = middle.dot(plane.direction),
            silhouette = Silhouette(
                halfWidth = halfWidth,
                halfHeight = (mixture.height * 0.48 + 0.55 * margin) * plane.cosine + halfWidth * plane.sine,
                deviationAcross = deviation.across.coerceAtLeast(0.05),
                deviationUp = deviation.up.coerceAtLeast(0.05),
            ),
        )
    }
}
