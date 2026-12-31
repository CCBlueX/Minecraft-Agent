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

import net.ccbluex.agent.math.ViewRotation

/**
 * The view to shoot a player along, and how likely that hits, from 0 to 1.
 *
 * From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L46-L49)
 */
public class Aim internal constructor(
    internal val launch: Launch,
    internal val odds: Odds,
    internal val flight: Flight,
    public val hitChance: Double,
) {
    public val rotation: ViewRotation get() = flight.rotation

    internal val distance: Double get() = launch.eye.distanceTo(odds.pos)

    /**
     * The same arrow along [view] instead.
     */
    internal fun along(view: ViewRotation): Aim {
        val flight = Flight(view, flight.ticks)
        return Aim(launch, odds, flight, odds.hitChance(launch, flight))
    }
}
