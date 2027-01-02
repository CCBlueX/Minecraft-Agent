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

@file:JvmName("NavigatorKt")

package net.ccbluex.agent.navigation

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.tick.tickUntil

/**
 * Walks to [goal] and returns how it ended, waiting on the coroutine's [net.ccbluex.agent.tick.Ticker]; the host
 * goes on calling [Navigator.tick]. Cancelling the caller or a failing requirement drops the walk without a report.
 *
 * @agent claude-opus-5-5
 */
public suspend fun Navigator.walkTo(goal: Vec3, radius: Double = DestinationSource.DEFAULT_RADIUS): Ending =
    walkTo(NearDestination(goal, radius))

/**
 * Walks to [destination], see [walkTo].
 *
 * @agent claude-opus-5-5
 */
public suspend fun Navigator.walkTo(destination: Destination): Ending {
    var ending: Ending? = null
    val walk = startWalk(destination) { ending = it }
    try {
        tickUntil { ending != null }
        return checkNotNull(ending)
    } finally {
        if (ending == null) drop(walk)
    }
}
