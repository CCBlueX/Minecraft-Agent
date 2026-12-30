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
import net.ccbluex.agent.simulation.PlayerMotion

/**
 * One tick of a run: the yaw, whether the player sprints forward, its side key, 1 for left, whether it jumps or
 * sneaks, and where it is after it.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Tick(
    val yRot: Float,
    val isForward: Boolean,
    val strafe: Int,
    val isJumping: Boolean,
    val position: Vec3,
    val isSneaking: Boolean = false,
) {

    val forward: Int
        get() = if (isForward) 1 else 0
}

/**
 * A way to the goal worked out to the tick, from start to finish.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Run private constructor(
    val landings: List<Landing>,
    val points: List<Vec3>,
    val ticks: List<Tick>,
    private val markTicks: IntArray,
) {

    constructor(end: Landing) : this(generateSequence(end) { it.from }.toList().asReversed())

    private constructor(chain: List<Landing>) : this(
        landings = chain,
        points = chain.map { it.position },
        ticks = chain.zipWithNext().flatMap { (from, to) ->
            val runner = from.runner.copy()
            List(to.tick - from.tick) { tick ->
                runner.tick(to.hop, tick)
                Tick(
                    yRot = runner.yRot,
                    isForward = to.hop.isForward(tick),
                    strafe = runner.strafe,
                    isJumping = runner.isJumping,
                    position = runner.motion.position,
                    isSneaking = runner.isSneaking,
                )
            }
        },
        markTicks = IntArray(chain.size) { chain[it].tick },
    )

    /**
     * Landmark positions strictly after [tick].
     *
     * @agent gemini-4-neon
     */
    fun ahead(tick: Int): List<Vec3> = buildList {
        for (i in markTicks.indices) {
            if (markTicks[i] > tick) add(points[i])
        }
    }

    /**
     * Whether the keys from tick [next] on still take [motion] along this run.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun canFollow(motion: PlayerMotion, next: Int): Boolean {
        val ahead = ticks.subList(next, minOf(next + AHEAD, ticks.size))
        ahead.forEach { motion.tick(it.yRot, it.forward, it.strafe, it.isJumping, it.isForward, it.isSneaking) }
        return motion.position.closerThan(ahead.last().position, MAX_DRIFT)
    }

    companion object {
        private const val AHEAD = 40
        private const val MAX_DRIFT = 0.5

        /**
         * Builds a run from a tick sequence starting at [start].
         *
         * @agent gemini-4-neon
         */
        fun fromTicks(start: Vec3, ticks: List<Tick>): Run {
            val points = ArrayList<Vec3>()
            val marks = ArrayList<Int>()
            points.add(start)
            marks.add(0)
            for (i in ticks.indices) {
                if (ticks[i].isJumping) {
                    points.add(if (i > 0) ticks[i - 1].position else start)
                    marks.add(i)
                }
            }
            if (ticks.isNotEmpty() && marks.last() != ticks.size) {
                points.add(ticks.last().position)
                marks.add(ticks.size)
            }
            return Run(emptyList(), points, ticks, IntArray(marks.size) { marks[it] })
        }
    }
}
