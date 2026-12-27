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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion
import kotlin.math.abs
import kotlin.math.atan2

/**
 * The way of [run], which tells a player close to it how far along it is.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Lane(run: Run, width: Double = WIDTH, private val maxHeight: Double = HEIGHT) {

    private val size = run.ticks.size + 1
    private val lastIndex = size - 1
    private val widthSqr = width * width
    private val px = DoubleArray(size)
    private val py = DoubleArray(size)
    private val pz = DoubleArray(size)
    private val scaleX = DoubleArray(size)
    private val scaleZ = DoubleArray(size)
    private val forwardYaw = FloatArray(size)

    val lastTick: Int
        get() = lastIndex

    init {
        val start = run.points.first()
        px[0] = start.x
        py[0] = start.y
        pz[0] = start.z
        for (i in run.ticks.indices) {
            val pos = run.ticks[i].position
            px[i + 1] = pos.x
            py[i + 1] = pos.y
            pz[i + 1] = pos.z
        }
        for (place in 0 until size) {
            val first = maxOf(place - 5, 0)
            val last = minOf(place + 5, lastIndex)
            val span = maxOf(last - first, 1).toDouble()
            val sx = (px[last] - px[first]) / span
            val sz = (pz[last] - pz[first]) / span
            val scale = maxOf(sx * sx + sz * sz, MIN_SPEED * MIN_SPEED)
            scaleX[place] = sx / scale
            scaleZ[place] = sz / scale
            val dFirst = minOf(place, maxOf(lastIndex - 1, 0))
            val dLast = minOf(place + 5, lastIndex)
            forwardYaw[place] = (atan2(-(px[dLast] - px[dFirst]), pz[dLast] - pz[dFirst]) * Mth.RAD_TO_DEG).toFloat()
        }
    }

    /**
     * The tick of the run closest to [motion], which came [ticks] on from the one at [place]; null away from it.
     */
    fun place(motion: PlayerMotion, place: Int, ticks: Int): Int? {
        val from = maxOf(place - 4, 0)
        val to = minOf(place + ticks * 2 + 10, lastIndex)
        val x = motion.x
        val y = motion.y
        val z = motion.z
        var best = -1
        var bestDistSqr = widthSqr
        for (i in from..to) {
            val dy = py[i] - y
            if (abs(dy) >= maxHeight) continue
            val dx = px[i] - x
            val dz = pz[i] - z
            val distSqr = dx * dx + dz * dz
            if (distSqr < bestDistSqr) {
                bestDistSqr = distSqr
                best = i
            }
        }
        return if (best >= 0) best else null
    }

    /**
     * The ticks left from [motion] at [place], fewer the further ahead and the faster it is.
     */
    fun left(motion: PlayerMotion, place: Int): Float {
        val sx = scaleX[place]
        val sz = scaleZ[place]
        val along = (motion.x - px[place]) * sx + (motion.z - pz[place]) * sz
        val pace = motion.deltaX * sx + motion.deltaZ * sz
        return (lastIndex - place - Mth.clamp(along, -4.0, 4.0) - pace * SPEED_WORTH).toFloat()
    }

    /**
     * Forward yaw looking ahead along the lane from [place].
     *
     * @agent gemini-4-neon
     */
    fun heading(place: Int): Float = forwardYaw[place]

    companion object {
        const val WIDTH = 2.5
        const val HEIGHT = 1.6
        private const val MIN_SPEED = 0.08

        /**
         * The ticks a player at full speed is ahead of one standing still.
         */
        const val SPEED_WORTH = 5.0
    }
}
