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
import net.ccbluex.agent.math.right
import kotlin.math.abs

/**
 * Finds the flight of [launch] that most likely hits a player who moves as one of the modes of [mixture] has it.
 *
 * From LiquidBounce: [AutoBowAiAimSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiAimSolver.kt#L59-L340)
 */
internal class AimSearch(private val mixture: AnchoredMixture, private val launch: Launch) {

    /**
     * The best aim with this [clearance], null when there is none.
     */
    fun find(clearance: Clearance): Aim? {
        val ticks = flightTicks()
        var odds = MixedOdds(mixture, launch, ticks)
        val median = odds.median
        var impact = launch.flightTo { median }?.let { launch.impactOf(it) }
            ?: median.subtract(launch.source).normalize()
        var best = odds.bestPoint(impact)
        val flight = launch.flightTo { best }
        if (flight != null && abs(flight.ticks - ticks) > 0.25) {
            odds = MixedOdds(mixture, launch, flight.ticks)
            impact = launch.impactOf(flight)
            best = odds.bestPoint(impact)
        }
        return pick(odds, points(odds, best, impact.right()), clearance)
    }

    /**
     * How long an arrow flies to where the modes lead on average.
     */
    private fun flightTicks(): Double {
        val distance = averageAt(0.0).distanceTo(launch.source)
        val longest = (distance / launch.speed * 1.85).coerceIn(2.0, 75.0)
        return (0..20).map { 0.5 + (longest - 0.5) * it / 20.0 }.minBy { ticks ->
            abs(launch.neededSpeed(averageAt(ticks).add(0.0, mixture.height * 0.5, 0.0), ticks) - launch.speed)
        }
    }

    private fun averageAt(ticks: Double): Vec3 = (0 until mixture.modeCount).fold(Vec3.ZERO) { sum, mode ->
        sum.add(mixture.feetAt(mode, ticks).scale(mixture.weight(mode)))
    }

    /**
     * What to aim at: [best], and around it and in the most likely modes what may be free when that is not.
     */
    private fun points(odds: MixedOdds, best: Vec3, right: Vec3): List<Vec3> {
        val height = mixture.height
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
        odds.own?.takeIf { it.distanceToSqr(best) > 0.02 }?.let {
            points += it
            points += it.add(0.0, height * 0.16, 0.0)
        }
        if (odds.median.distanceToSqr(best) > 0.04) {
            points += odds.median
        }
        if (odds.mean.distanceToSqr(best) > 0.05 && odds.mean.distanceToSqr(odds.median) > 0.05) {
            points += odds.mean
        }
        odds.mostLikely.asSequence()
            .map { middleIn(it, odds) }
            .filter { it.distanceToSqr(best) > 0.09 }
            .take(2)
            .forEach {
                points += it
                points += it.add(0.0, height * 0.18, 0.0)
            }
        return points
    }

    /**
     * Where an arrow meets the player if it moves just as [mode] has it.
     */
    private fun middleIn(mode: Int, odds: MixedOdds): Vec3 {
        val middle = odds.middles[mode]
        val flight = launch.flightTo { middle } ?: return middle
        return odds.middleAt(mode, flight.ticks)
    }

    private fun pick(odds: MixedOdds, points: List<Vec3>, clearance: Clearance): Aim? {
        val aims = points.mapNotNull { point -> launch.flightTo { point }?.let { aim(odds, point, it) } }
        val free = aims.associateWith { launch.clearance(it.flight, below = 0.12) }
        val wide = aims.filter { free.getValue(it) >= Launch.WIDE }.maxByOrNull { it.hitChance }
        val clear = aims.filter { free.getValue(it) > 0.0 }.maxByOrNull { free.getValue(it) * it.hitChance }
        return wide ?: when (clearance) {
            Clearance.WIDE -> null
            Clearance.CLEAR -> clear
            Clearance.ANY -> clear ?: aims.maxByOrNull { it.hitChance }
        }
    }

    private fun aim(odds: MixedOdds, point: Vec3, flight: Flight): Aim {
        val impact = launch.impactOf(flight)
        val distance = point.distanceTo(launch.source)
        val hitChance = if (distance >= 38.0) {
            odds.cautiousHitChance(point, impact, flight.ticks, distance)
        } else {
            odds.hitChance(point, impact, flight.ticks)
        }
        return Aim(launch, odds, flight, hitChance)
    }
}
