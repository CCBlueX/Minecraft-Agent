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

package net.ccbluex.agent.skills.shoot.mixture

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.math.gaussianBend
import net.ccbluex.agent.math.gaussianShare
import net.ccbluex.agent.math.gaussianSlope
import net.ccbluex.agent.skills.shoot.ImpactPlane
import net.ccbluex.agent.skills.shoot.Silhouette

/**
 * All places a player may be at, as an arrow sees them on the [plane] it crosses.
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L54-L173)
 */
internal class ModeProjection(private val plane: ImpactPlane, private val places: List<Place>) {

    /**
     * The middle of the player [across], [up] and [deep] along the axes of the plane, as likely as [weight] says.
     */
    class Place(
        val weight: Double,
        val across: Double,
        val up: Double,
        val deep: Double,
        val silhouette: Silhouette,
    ) {
        fun weighed(share: Double) =
            Place(weight = weight * share, across = across, up = up, deep = deep, silhouette = silhouette)
    }

    private class Point(val across: Double, val up: Double, val hitChance: Double)

    /**
     * This and [other] on the same plane, which gets a [share] of all weight.
     */
    fun mixedWith(other: ModeProjection, share: Double): ModeProjection =
        ModeProjection(plane, places.map { it.weighed(1.0 - share) } + other.places.map { it.weighed(share) })

    /**
     * How likely an arrow through [point] hits.
     */
    fun hitChance(point: Vec3): Double = hitChance(point.dot(plane.across), point.dot(plane.up))

    private fun hitChance(across: Double, up: Double): Double =
        places.sumOf { it.weight * it.silhouette.hitChance(across - it.across, up - it.up) }

    /**
     * The point an arrow hits most likely through, searched for from each of [starts].
     */
    fun bestPoint(starts: List<Vec3>): Vec3 {
        val best = starts.map { climb(pointAt(it.dot(plane.across), it.dot(plane.up))) }.maxBy { it.hitChance }
        return plane.across.scale(best.across).fma(best.up, plane.up).fma(deepAt(best), plane.direction)
    }

    private fun pointAt(across: Double, up: Double) = Point(across, up, hitChance(across, up))

    /**
     * Goes uphill from [start] in steps after Newton, and half the way back from each that went too far.
     */
    private fun climb(start: Point): Point {
        var best = start
        var across = start.across
        var up = start.up
        repeat(6) {
            val next = step(across, up)
            if (next.hitChance > best.hitChance) {
                best = next
                across = next.across
                up = next.up
            } else {
                across = 0.5 * (across + next.across)
                up = 0.5 * (up + next.up)
            }
        }
        return best
    }

    private fun step(across: Double, up: Double): Point {
        var slopeAcross = 0.0
        var slopeUp = 0.0
        var bendAcross = 0.0
        var bendUp = 0.0
        for (place in places) {
            val shape = place.silhouette
            val dx = across - place.across
            val dy = up - place.up
            val shareAcross = place.weight * gaussianShare(dy, shape.halfHeight, shape.deviationUp)
            val shareUp = place.weight * gaussianShare(dx, shape.halfWidth, shape.deviationAcross)
            slopeAcross += shareAcross * gaussianSlope(dx, shape.halfWidth, shape.deviationAcross)
            slopeUp += shareUp * gaussianSlope(dy, shape.halfHeight, shape.deviationUp)
            bendAcross += shareAcross * gaussianBend(dx, shape.halfWidth, shape.deviationAcross)
            bendUp += shareUp * gaussianBend(dy, shape.halfHeight, shape.deviationUp)
        }
        return pointAt(
            across + 0.75 * (slopeAcross / maxOf(bendAcross, 0.25)).coerceIn(-0.45, 0.45),
            up + 0.75 * (slopeUp / maxOf(bendUp, 0.25)).coerceIn(-0.45, 0.45),
        )
    }

    /**
     * How deep the player is where an arrow through [point] hits it.
     */
    private fun deepAt(point: Point): Double {
        val shares = places.map {
            it.weight * it.silhouette.hitChance(point.across - it.across, point.up - it.up)
        }
        val sum = shares.sum()
        return if (sum > 1.0E-9) {
            places.indices.sumOf { shares[it] * places[it].deep } / sum
        } else {
            places.sumOf { it.weight * it.deep }
        }
    }
}
