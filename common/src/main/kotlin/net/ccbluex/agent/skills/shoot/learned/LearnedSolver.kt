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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.math.right
import net.ccbluex.agent.skills.shoot.Clearance
import net.ccbluex.agent.skills.shoot.Flight
import net.ccbluex.agent.skills.shoot.Launch
import net.ccbluex.agent.skills.shoot.Solution
import kotlin.math.abs

/**
 * Finds the flight of [launch] that most likely hits a player who goes one of [ways].
 *
 * From LiquidBounce: [AutoBowAiAimSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiAimSolver.kt#L59-L340)
 */
internal class LearnedSolver(private val ways: Ways, private val launch: Launch) {

    /**
     * The best flight with this [clearance], null when there is none.
     */
    fun solve(clearance: Clearance): Solution? {
        val ticks = flightTicks() ?: return null
        var arrival = Arrival(ways, launch, ticks)
        val median = arrival.median
        var impact = launch.flightTo { median }?.let { launch.impactOf(it) }
            ?: median.subtract(launch.source).normalize()
        var best = arrival.bestPoint(impact)
        val flight = launch.flightTo { best }
        if (flight != null && abs(flight.ticks - ticks) > 0.25) {
            arrival = Arrival(ways, launch, flight.ticks)
            impact = launch.impactOf(flight)
            best = arrival.bestPoint(impact)
        }
        return pick(arrival, points(arrival, best, impact.right()), clearance)
    }

    /**
     * How long an arrow flies to where the ways lead on average.
     */
    private fun flightTicks(): Double? {
        val speed = launch.shot.speed
        if (speed < 0.1) {
            return null
        }
        val distance = averageAt(0.0).distanceTo(launch.source)
        val longest = (distance / speed * 1.85).coerceIn(2.0, 75.0)
        return (0..20).map { 0.5 + (longest - 0.5) * it / 20.0 }.minBy { ticks ->
            abs(launch.neededSpeed(averageAt(ticks).add(0.0, ways.height * 0.5, 0.0), ticks) - speed)
        }
    }

    private fun averageAt(ticks: Double): Vec3 = (0 until ways.size).fold(Vec3.ZERO) { sum, way ->
        sum.add(ways.feetAt(way, ticks).scale(ways.weight(way)))
    }

    /**
     * What to aim at: [best], and around it and on the most likely ways what may be free when that is not.
     */
    private fun points(arrival: Arrival, best: Vec3, right: Vec3): List<Vec3> {
        val height = ways.height
        val points = arrayListOf(
            best,
            best.add(0.0, height * 0.10, 0.0),
            best.add(0.0, height * 0.20, 0.0),
            best.add(0.0, height * 0.34, 0.0),
            best.add(0.0, height * -0.10, 0.0),
            best.add(0.0, height * 0.04, 0.0).fma(0.20, right),
            best.add(0.0, height * 0.04, 0.0).fma(-0.20, right),
            best.add(0.0, height * 0.20, 0.0).fma(0.22, right),
            best.add(0.0, height * 0.20, 0.0).fma(-0.22, right),
        )
        arrival.own?.takeIf { it.distanceToSqr(best) > 0.02 }?.let {
            points += it
            points += it.add(0.0, height * 0.16, 0.0)
        }
        if (arrival.median.distanceToSqr(best) > 0.04) {
            points += arrival.median
        }
        if (arrival.mean.distanceToSqr(best) > 0.05 && arrival.mean.distanceToSqr(arrival.median) > 0.05) {
            points += arrival.mean
        }
        arrival.mostLikely.asSequence()
            .map { middleOn(arrival, it) }
            .filter { it.distanceToSqr(best) > 0.09 }
            .take(2)
            .forEach {
                points += it
                points += it.add(0.0, height * 0.18, 0.0)
            }
        return points
    }

    /**
     * Where an arrow meets the player if it goes just that [way].
     */
    private fun middleOn(arrival: Arrival, way: Int): Vec3 {
        val middle = arrival.middles[way]
        val flight = launch.flightTo { middle } ?: return middle
        return arrival.middleAt(way, flight.ticks)
    }

    private fun pick(arrival: Arrival, points: List<Vec3>, clearance: Clearance): Solution? {
        val solutions = points.mapNotNull { point -> launch.flightTo { point }?.let { solution(arrival, point, it) } }
        val free = solutions.associateWith { launch.clearance(it.flight, below = 0.12) }
        val wide = solutions.filter { free.getValue(it) >= Launch.WIDE }.maxByOrNull { it.hitChance }
        val clear = solutions.filter { free.getValue(it) > 0.0 }.maxByOrNull { free.getValue(it) * it.hitChance }
        return wide ?: when (clearance) {
            Clearance.WIDE -> null
            Clearance.CLEAR -> clear
            Clearance.ANY -> clear ?: solutions.maxByOrNull { it.hitChance }
        }
    }

    private fun solution(arrival: Arrival, point: Vec3, flight: Flight): Solution {
        val impact = launch.impactOf(flight)
        val distance = point.distanceTo(launch.source)
        val hitChance = if (distance >= 38.0) {
            arrival.cautiousHitChance(point, impact, flight.ticks, distance)
        } else {
            arrival.hitChance(point, impact, flight.ticks)
        }
        return Solution(launch, arrival, flight, hitChance)
    }
}
