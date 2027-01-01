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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.math.Vec3

/**
 * Where [hop] took [runner] from [from]: on the ground or at the goal, [tick] ticks into the run, about [left] ticks
 * from the goal and as far along the [Lane] as its run is at tick [place]. [index] is its place among the landings of
 * that run, -1 for one of another. The start is a landing without [from], whose [hop] never happened.
 *
 * @agent claude-opus-5-6
 */
internal class Landing(
    val from: Landing?,
    val hop: Hop,
    val runner: Runner,
    val tick: Int,
    val place: Int,
    val left: Float,
    val index: Int,
) {

    val position: Vec3 = runner.motion.position

    /**
     * The ticks the whole run takes by way of here, as far as known.
     */
    val total: Float
        get() = tick + left
}
