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
 * What the [AimSearch] found: a [flight] to [target], and where [target] may be when it arrives.
 *
 * @agent claude-opus-5-6
 */
internal class Found(
    val launch: Launch,
    val target: AimTarget,
    private val hitMap: HitMap,
    val flight: Flight,
) {
    val rotation: ViewRotation get() = flight.rotation

    val hitChance: Double = hitMap.hitChance(launch.arrivalOf(flight))

    val distance: Double get() = launch.eye.distanceTo(target.pos)

    val visibleShare: Double get() = hitMap.visibleShare(launch::isVisible)

    val aim: Aim get() = Aim(rotation, hitChance, flight.ticks)

    /**
     * The same arrow along [view] instead.
     */
    fun along(view: ViewRotation): Found = Found(launch, target, hitMap, Flight(view, flight.ticks))
}
