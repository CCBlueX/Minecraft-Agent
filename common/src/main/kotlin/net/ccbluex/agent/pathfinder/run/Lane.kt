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

import net.ccbluex.agent.math.horizontalDistanceToSqr
import net.ccbluex.agent.simulation.PlayerMotion

/**
 * The way of [run], which tells a player close to it how far along it is.
 *
 * @agent claude-opus-5-6
 */
internal class Lane(run: Run) {

    private val points = listOf(run.points.first()) + run.ticks.map { it.position }

    /**
     * The tick of the run closest to [motion], which came [ticks] on from the one at [place]; null away from it.
     */
    fun place(motion: PlayerMotion, place: Int, ticks: Int): Int? {
        val position = motion.position
        return (maxOf(place - 4, 0)..minOf(place + ticks * 2 + 10, points.lastIndex))
            .filter { points[it].closerThan(position, WIDTH, HEIGHT) }
            .minByOrNull { points[it].horizontalDistanceToSqr(position) }
    }

    /**
     * The ticks left from [motion] at [place], fewer the further ahead and the faster it is.
     */
    fun left(motion: PlayerMotion, place: Int): Float {
        val first = maxOf(place - 5, 0)
        val last = minOf(place + 5, points.lastIndex)
        val speed = points[last].subtract(points[first]).scale(1.0 / (last - first))
        val scale = maxOf(speed.horizontalDistanceSqr(), MIN_SPEED * MIN_SPEED)
        val point = points[place]
        val along = ((motion.x - point.x) * speed.x + (motion.z - point.z) * speed.z) / scale
        val pace = (motion.deltaX * speed.x + motion.deltaZ * speed.z) / scale
        return (points.lastIndex - place - along.coerceIn(-4.0, 4.0) - pace * SPEED_WORTH).toFloat()
    }

    companion object {
        private const val WIDTH = 2.5
        private const val HEIGHT = 1.6
        private const val MIN_SPEED = 0.08

        /**
         * The ticks a player at full speed is ahead of one standing still.
         */
        const val SPEED_WORTH = 5.0
    }
}
