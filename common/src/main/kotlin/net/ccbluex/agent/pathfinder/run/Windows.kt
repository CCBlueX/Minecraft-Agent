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

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Picks the slowest non-overlapping tick windows of a [Run] so a focused [Beam] pass can widen its search where ticks
 * are being lost (tight turns, extra ground ticks, slow drops or water exits).
 *
 * @agent gemini-4-neon
 */
internal object Windows {

    data class Segment(val startTick: Int, val focusEnd: Int)

    /**
     * Up to [maxCount] windows ordered from slowest to fastest, each starting [LEAD_IN] ticks before the slow span.
     */
    fun slowest(run: Run, maxCount: Int = 3): List<Segment> {
        val ticks = run.ticks
        val n = ticks.size
        if (n < MIN_RUN_TICKS) return emptyList()
        val startPos = run.points.first()
        val speeds = DoubleArray(n)
        for (i in 0 until n) {
            val prev = if (i == 0) startPos else ticks[i - 1].position
            val cur = ticks[i].position
            val horiz = hypot(cur.x - prev.x, cur.z - prev.z)
            val vert = abs(cur.y - prev.y)
            speeds[i] = horiz + vert * VERT_CREDIT
        }
        val candidates = ArrayList<Pair<Int, Double>>()
        var start = 0
        while (start + WINDOW <= n - SUFFIX_GUARD) {
            var sum = 0.0
            for (i in start until start + WINDOW) sum += speeds[i]
            candidates.add(start to sum)
            start += STRIDE
        }
        candidates.sortBy { it.second }
        val picked = ArrayList<Segment>(maxCount)
        for ((winStart, _) in candidates) {
            if (picked.any { abs(it.startTick - maxOf(0, winStart - LEAD_IN)) < MIN_SEPARATION }) continue
            val from = maxOf(0, winStart - LEAD_IN)
            val end = minOf(n, winStart + WINDOW + LEAD_OUT)
            picked.add(Segment(from, end))
            if (picked.size >= maxCount) break
        }
        return picked
    }

    private const val MIN_RUN_TICKS = 75
    private const val WINDOW = 28
    private const val STRIDE = 10
    private const val LEAD_IN = 16
    private const val LEAD_OUT = 20
    private const val SUFFIX_GUARD = 24
    private const val MIN_SEPARATION = 36
    private const val VERT_CREDIT = 0.25
}
