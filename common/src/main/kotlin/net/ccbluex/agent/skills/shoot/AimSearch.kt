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
 * Finds the flight of [launch] that most likely hits [target], at [aimHeight] of its body when given.
 *
 * From LiquidBounce: [AutoBowAiAimSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiAimSolver.kt#L59-L340)
 *
 * @agent claude-opus-5-6
 */
internal class AimSearch(private val target: AimTarget, private val launch: Launch, private val aimHeight: Double?) {

    /**
     * @agent gemini-4-neon
     */
    fun find(clearance: Clearance): Found? {
        var flight = launch.flightTo(target.pos.add(0.0, 0.5 * target.height, 0.0)) ?: return null
        repeat(3) {
            val hitMap = launch.hitMap(target, flight)
            val best = (hitMap.bestPoint() ?: return null)
                .add(0.0, aimHeight?.let { (it - 0.5) * target.height } ?: 0.0, 0.0)
            val ticks = flight.ticks
            flight = launch.flightTo(best) ?: return null
            if (abs(flight.ticks - ticks) < 0.3 || it == 2) {
                return pick(hitMap, flight, best, clearance)
            }
        }
        return null
    }

    /**
     * @agent gemini-4-neon
     */
    private fun pick(hitMap: HitMap, flight: Flight, point: Vec3, clearance: Clearance): Found? {
        val first = Found(launch, target, hitMap, flight)
        val firstClearance = launch.clearance(flight)
        if (firstClearance >= Launch.WIDE) {
            return first
        }
        val aims = spotsAround(hitMap, point).mapNotNull { spot ->
            launch.flightTo(spot)?.let { Found(launch, target, hitMap, it) }
        }
        val free = aims.associateWith { launch.clearance(it.flight) } + (first to firstClearance)
        val wide = free.filterValues { it >= Launch.WIDE }.keys.maxByOrNull { it.hitChance }
        val clear = free.filterValues { it > 0.0 }.maxByOrNull { (aim, share) -> share * aim.hitChance }?.key
        return wide ?: when (clearance) {
            Clearance.WIDE -> null
            Clearance.CLEAR -> clear
            Clearance.ANY -> clear ?: first
        }
    }

    private fun spotsAround(hitMap: HitMap, best: Vec3): List<Vec3> {
        val height = target.height
        val right = best.subtract(launch.source).right()
        val around = listOf(
            0.10 to 0.0, 0.20 to 0.0, 0.34 to 0.0, -0.10 to 0.0, 0.04 to 0.2, 0.04 to -0.2, 0.20 to 0.22, 0.20 to -0.22,
        ).map { (up, aside) -> best.add(0.0, height * up, 0.0).fma(aside, right) }
        val elsewhere = hitMap.likeliest(2).filter { it.distanceToSqr(best) > 0.09 }
            .flatMap { listOf(it, it.add(0.0, height * 0.18, 0.0)) }
        return around + elsewhere
    }
}
