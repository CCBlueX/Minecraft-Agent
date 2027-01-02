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
import net.ccbluex.agent.math.gaussianBend
import net.ccbluex.agent.math.gaussianShare
import net.ccbluex.agent.math.gaussianSlope
import net.ccbluex.agent.math.right
import net.ccbluex.agent.prediction.Place
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * How likely something that comes in along [direction], and is off by [spread], hits a player at one of [places], who
 * is [height] tall and as good as [margin] bigger than its box.
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L54-L173)
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class HitMap(
    private val direction: Vec3,
    private val places: List<Place>,
    private val height: Double,
    halfWidth: Double,
    margin: Double,
    spread: Double,
) {
    private val across = direction.right()
    private val up = across.cross(direction)
    private val width = halfWidth + margin
    private val rise = (0.5 * height + margin) * direction.horizontalDistance() + width * abs(direction.y)

    private val sum = places.sumOf { it.weight }
    private val weights = if (sum.isFinite() && sum > 0.0 && places.all { it.weight.isFinite() && it.weight >= 0.0 }) {
        DoubleArray(places.size) { places[it].weight / sum }
    } else {
        DoubleArray(0)
    }
    private val middles = places.map { it.feet.add(0.0, 0.5 * height, 0.0) }
    private val xs = DoubleArray(places.size) { middles[it].dot(across) }
    private val ys = DoubleArray(places.size) { middles[it].dot(up) }
    private val xDeviations = DoubleArray(places.size) { deviation(places[it], across, spread) }
    private val yDeviations = DoubleArray(places.size) { deviation(places[it], up, spread) }

    private fun deviation(place: Place, axis: Vec3, spread: Double): Double =
        sqrt(place.varianceAlong(axis) + spread * spread).coerceAtLeast(0.05)

    private inner class Point(val x: Double, val y: Double) {
        val hitChance = weights.indices.sumOf { chanceAt(it) }

        fun chanceAt(place: Int): Double = weights[place] *
            gaussianShare(x - xs[place], width, xDeviations[place]) *
            gaussianShare(y - ys[place], rise, yDeviations[place])
    }

    fun hitChance(point: Vec3): Double = Point(point.dot(across), point.dot(up)).hitChance

    /**
     * The share of them that goes where it [isVisible].
     */
    fun visibleShare(isVisible: (Vec3) -> Boolean): Double = weights.indices.sumOf {
        if (weights[it] >= 0.05 && isVisible(places[it].feet.add(0.0, minOf(1.15, height), 0.0))) weights[it] else 0.0
    }

    /**
     * The middle of the player in the likeliest places, from the likeliest on.
     */
    fun likeliest(count: Int): List<Vec3> =
        weights.indices.sortedByDescending { weights[it] }.take(count).map { middles[it] }

    /**
     * The point that is hit most likely, searched for from the best two of all places and their mean.
     *
     * @agent gemini-4-neon
     */
    fun bestPoint(): Vec3? {
        if (weights.isEmpty()) {
            return null
        }
        val mean = Point(weights.indices.sumOf { weights[it] * xs[it] }, weights.indices.sumOf { weights[it] * ys[it] })
        val starts = weights.indices.map { Point(xs[it], ys[it]) } + mean
        val best = starts.sortedByDescending { it.hitChance }.take(2).map(::climb).maxBy { it.hitChance }
        return across.scale(best.x).fma(best.y, up).fma(depthAt(best), direction)
    }

    private fun climb(start: Point): Point {
        var best = start
        var x = start.x
        var y = start.y
        repeat(6) {
            val next = step(x, y)
            if (next.hitChance > best.hitChance) {
                best = next
                x = next.x
                y = next.y
            } else {
                x = 0.5 * (x + next.x)
                y = 0.5 * (y + next.y)
            }
        }
        return best
    }

    private fun step(x: Double, y: Double): Point {
        var xSlope = 0.0
        var ySlope = 0.0
        var xBend = 0.0
        var yBend = 0.0
        for (i in weights.indices) {
            val dx = x - xs[i]
            val dy = y - ys[i]
            val xShare = weights[i] * gaussianShare(dy, rise, yDeviations[i])
            val yShare = weights[i] * gaussianShare(dx, width, xDeviations[i])
            xSlope += xShare * gaussianSlope(dx, width, xDeviations[i])
            ySlope += yShare * gaussianSlope(dy, rise, yDeviations[i])
            xBend += xShare * gaussianBend(dx, width, xDeviations[i])
            yBend += yShare * gaussianBend(dy, rise, yDeviations[i])
        }
        return Point(
            x + 0.75 * (xSlope / maxOf(xBend, 0.25)).coerceIn(-0.45, 0.45),
            y + 0.75 * (ySlope / maxOf(yBend, 0.25)).coerceIn(-0.45, 0.45),
        )
    }

    private fun depthAt(point: Point): Double {
        val chance = point.hitChance
        return if (chance > 1.0E-9) {
            weights.indices.sumOf { point.chanceAt(it) * middles[it].dot(direction) } / chance
        } else {
            weights.indices.sumOf { weights[it] * middles[it].dot(direction) }
        }
    }

    companion object {
        /**
         * Where the feet of who is at one of [places] are likeliest, as something that falls on it from above hits it.
         *
         * @agent gemini-4-neon
         */
        fun likeliestFeet(places: List<Place>, height: Double, halfWidth: Double): Vec3? {
            val hitMap = HitMap(Vec3(0.0, -1.0, 0.0), places, height, halfWidth, margin = 0.3, spread = 0.0)
            return hitMap.bestPoint()?.subtract(0.0, height / 2.0, 0.0)
        }
    }
}
