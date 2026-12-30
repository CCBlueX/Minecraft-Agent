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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.shoot.Deviation
import net.ccbluex.agent.skills.shoot.Flight
import net.ccbluex.agent.skills.shoot.ImpactPlane
import net.ccbluex.agent.skills.shoot.Launch
import net.ccbluex.agent.skills.shoot.Outlook
import net.ccbluex.agent.skills.shoot.Silhouette
import kotlin.math.sqrt

/**
 * Where the player is once the arrow of [launch] has flown for [ticks]: on one of [ways], as far as the blocks there
 * allow, or where this library's own prediction has it.
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L175-L614)
 */
internal class Arrival(private val ways: Ways, private val launch: Launch, val ticks: Double) : Outlook {

    private val weights = DoubleArray(ways.size) { ways.weight(it) }

    /**
     * How much higher than on its way the player is, because it stands on a block there.
     */
    private val rises = DoubleArray(ways.size)
    private val ownShare = ways.ownShare(ticks)

    init {
        for (way in weights.indices) {
            meetBlocks(way)
        }
        val sum = weights.sum()
        for (way in weights.indices) {
            weights[way] /= sum
        }
    }

    override val pos: Vec3 get() = ways.pos
    override val isStanding: Boolean get() = ways.own?.isStanding == true
    override val isLearned: Boolean get() = true

    /**
     * The middle of the body on each way.
     */
    val middles: List<Vec3> = weights.indices.map { middleAt(it, ticks) }

    /**
     * Where that is on average.
     */
    val mean: Vec3 = middles.foldIndexed(Vec3.ZERO) { way, sum, middle -> sum.add(middle.scale(weights[way])) }

    /**
     * The point closest to all of them, which one far off hardly moves.
     */
    val median: Vec3 = median()

    /**
     * Where the own prediction has the middle of the body, null without one.
     */
    val own: Vec3? = ways.own?.let { it.path.positionAt(it.lead + ticks).add(0.0, ownMiddle, 0.0) }

    /**
     * The ways from the most likely to the least.
     */
    val mostLikely: List<Int> = weights.indices.sortedByDescending { weights[it] }

    /**
     * An upright player is aimed at a little above the middle.
     */
    private val ownMiddle: Double
        get() = ways.height * 0.5 + if (isStanding && ways.own?.path?.isUpright == true) 0.08 else 0.0

    /**
     * The middle of the body on [way] once the arrow has flown for [ticks].
     */
    fun middleAt(way: Int, ticks: Double): Vec3 =
        ways.feetAt(way, ticks).add(0.0, rises[way] + ways.height * 0.5, 0.0)

    /**
     * The point that an arrow which comes in along [impact] hits most likely through.
     */
    fun bestPoint(impact: Vec3): Vec3 {
        val plane = ImpactPlane(impact)
        return learned(plane, ticks, doubt = 1.18, extraVariance = 0.015 * ways.age * ways.age)
            .mixedWith(own(plane, ticks), ownShare)
            .bestPoint(listOfNotNull(median, mean, own) + mostLikely.take(4).map { middles[it] })
    }

    /**
     * How likely an arrow hits that comes in at [point] along [impact] after [ticks].
     */
    fun hitChance(point: Vec3, impact: Vec3, ticks: Double): Double {
        val plane = ImpactPlane(impact)
        return learned(plane, ticks, doubt = 1.18).mixedWith(own(plane, ticks), ownShare).hitChance(point)
    }

    /**
     * As [hitChance], but with more doubt, above all about a player [distance] blocks away.
     */
    fun cautiousHitChance(point: Vec3, impact: Vec3, ticks: Double, distance: Double): Double {
        val plane = ImpactPlane(impact)
        val learned = learned(plane, ticks, doubt = 1.25)
        val own = own(plane, ticks)
        val chance = learned.mixedWith(own, ownShare).hitChance(point)
        return if (ways.own != null && distance >= 35.0) {
            minOf(chance, learned.mixedWith(own, 0.45).hitChance(point))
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
        val chest = 1.15 - ways.height * 0.5
        val learned = weights.indices.sumOf { way ->
            weights[way].takeIf { it >= 0.05 && launch.isVisible(middles[way].add(0.0, chest, 0.0)) } ?: 0.0
        }
        val own = ways.own ?: return learned
        return (1.0 - ownShare) * learned + ownShare * own.path.visibleShare(own.lead + ticks) { launch.isVisible(it) }
    }

    /**
     * Where a block is in the way, the player stands on it when it is low, else it rarely gets there.
     */
    private fun meetBlocks(way: Int) {
        val feet = ways.feetAt(way, ticks)
        val body = body(feet, bottom = 0.05, width = 0.52)
        if (isFree(body)) {
            if (ticks >= 6.0 && !isFree(body(ways.feetAt(way, ticks * 0.5), bottom = 0.65, width = 0.52))) {
                weights[way] *= 0.40
            }
            return
        }
        val step = AABB.ofSize(feet.add(0.0, 0.33, 0.0), 0.32, 0.62, 0.32)
        val rise = launch.level.getBlockCollisions(launch.shooter, step)
            .maxOfOrNull { it.max(Direction.Axis.Y) }
            ?.minus(feet.y)
        if (rise != null && rise in 0.0..0.62 && isFree(body.move(0.0, rise, 0.0))) {
            rises[way] = rise
        } else if (!isFree(body.move(0.0, 0.55, 0.0))) {
            weights[way] *= 0.25
        }
    }

    private fun body(feet: Vec3, bottom: Double, width: Double): AABB {
        val top = ways.height - 0.05
        return AABB.ofSize(feet.add(0.0, (bottom + top) * 0.5, 0.0), width, top - bottom, width)
    }

    private fun isFree(box: AABB): Boolean = launch.level.noBlockCollision(launch.shooter, box)

    private fun median(): Vec3 {
        var median = mean
        repeat(6) {
            var next = Vec3.ZERO
            var sum = 0.0
            for (way in weights.indices) {
                val off = middles[way].subtract(median).multiply(1.0, 0.5, 1.0)
                val pull = weights[way] / sqrt(off.lengthSqr() + 0.36)
                next = next.add(middles[way].scale(pull))
                sum += pull
            }
            median = next.scale(1.0 / sum)
        }
        return median
    }

    private fun learned(plane: ImpactPlane, ticks: Double, doubt: Double, extraVariance: Double = 0.0): Projection {
        val arrowSpread = launch.spreadAt(ticks)
        val variance = arrowSpread * arrowSpread + extraVariance
        return Projection(
            plane,
            weights.indices.map { way ->
                val spread = ways.spreadAt(way, ticks)
                val deviation = Deviation(
                    across = sqrt(spread.varianceAlong(plane.across) * doubt * doubt + variance),
                    up = sqrt(spread.varianceAlong(plane.up) * doubt * doubt + variance),
                )
                place(
                    plane = plane,
                    ticks = ticks,
                    weight = weights[way],
                    middle = middleAt(way, ticks),
                    deviation = deviation,
                )
            },
        )
    }

    private fun own(plane: ImpactPlane, ticks: Double): Projection {
        val own = ways.own ?: return Projection(plane, emptyList())
        val prediction = own.path.prediction
        val deviation = own.path.deviationAt(own.lead + ticks)
        return Projection(
            plane,
            prediction.courses.mapIndexed { i, course ->
                place(
                    plane = plane,
                    ticks = ticks,
                    weight = prediction.weights[i],
                    middle = course.positionAt(own.lead + ticks).add(0.0, ownMiddle, 0.0),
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
    ): Projection.Place {
        val margin = ((ticks - 2.0) / 20.0).coerceIn(0.0, 0.3)
        val halfWidth = 0.30 + 0.85 * margin
        return Projection.Place(
            weight = weight,
            across = middle.dot(plane.across),
            up = middle.dot(plane.up),
            deep = middle.dot(plane.direction),
            silhouette = Silhouette(
                halfWidth = halfWidth,
                halfHeight = (ways.height * 0.48 + 0.55 * margin) * plane.level + halfWidth * plane.steep,
                deviationAcross = deviation.across.coerceAtLeast(0.05),
                deviationUp = deviation.up.coerceAtLeast(0.05),
            ),
        )
    }
}
