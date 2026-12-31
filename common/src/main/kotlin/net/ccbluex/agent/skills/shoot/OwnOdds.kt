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
import net.ccbluex.agent.math.right
import net.ccbluex.agent.pathfinder.terrain.Terrain

/**
 * Goes by this library's own prediction alone: the [points] to aim at when an arrow leaves [lead] ticks after the
 * positions they start with.
 *
 * From LiquidBounce: [AutoBowArrowSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowSolver.kt#L48-L178)
 */
internal class OwnOdds(val points: AimPoints, val lead: Double) : Odds {

    /**
     * Where to aim at a body: how high above the feet, and how far to its side.
     */
    private class Spot(val height: Double, val aside: Double = 0.0)

    private val isSneaking = points.prediction.kinematics.sample.isSneaking

    /**
     * How tall the body is against the one the [spots] are on: less when it swims, sleeps or is scaled down.
     */
    private val scale = points.height / if (isSneaking) Terrain.CROUCH_HEIGHT else Terrain.PLAYER_HEIGHT

    override val pos: Vec3 get() = points.prediction.kinematics.pos
    override val isStanding: Boolean get() = points is StandingAimPoints
    override val hasMixture: Boolean get() = false

    /**
     * The flight of [launch] to the middle of the body when it gets there with room on all sides, else to what it hits
     * most likely of the spots around that are free; null when [clearance] rules all of them out.
     */
    fun aim(launch: Launch, clearance: Clearance): Aim? {
        val aside = points.positionAt(lead).subtract(launch.source).right()
        var wide: Flight? = null
        var wideChance = -1.0
        var clear: Flight? = null
        var any: Flight? = null
        for ((i, spot) in spots().withIndex()) {
            val offset = aside.scale(spot.aside).add(0.0, spot.height * scale, 0.0)
            val flight = launch.flightTo { points.positionAt(lead + it).add(offset) } ?: continue
            any = any ?: flight
            val free = launch.clearance(flight, below = 0.12)
            if (free >= Launch.WIDE) {
                if (i == 0) {
                    return aim(launch, flight)
                }
                val chance = hitChance(launch, flight)
                if (chance > wideChance) {
                    wide = flight
                    wideChance = chance
                }
            } else if (free > 0.0) {
                clear = clear ?: flight
            }
        }
        val flight = wide ?: when (clearance) {
            Clearance.WIDE -> null
            Clearance.CLEAR -> clear
            Clearance.ANY -> clear ?: any
        }
        return flight?.let { aim(launch, it) }
    }

    private fun aim(launch: Launch, flight: Flight): Aim =
        Aim(launch, this, flight, points.hitChanceAt(lead + flight.ticks))

    private fun spots(): List<Spot> {
        if (isSneaking) {
            return listOf(Spot(0.75), Spot(1.02), Spot(1.22), Spot(0.80, 0.20), Spot(0.80, -0.20), Spot(0.55))
        }
        val height = if (points.isUpright) 1.00 else 0.90
        val heightAside = maxOf(0.95, height)
        return listOf(
            Spot(height),
            Spot(1.18),
            Spot(1.38),
            Spot(heightAside, 0.20),
            Spot(heightAside, -0.20),
            Spot(1.22, 0.22),
            Spot(1.22, -0.22),
            Spot(0.62),
        )
    }

    override fun hitChance(launch: Launch, flight: Flight): Double {
        val feet = launch.arrivalOf(flight).subtract(0.0, points.middle, 0.0)
        return points.hitChanceAt(feet, lead + flight.ticks)
    }

    override fun visibleShare(launch: Launch, flight: Flight): Double =
        points.visibleShare(lead + flight.ticks) { launch.isVisible(it) }
}
