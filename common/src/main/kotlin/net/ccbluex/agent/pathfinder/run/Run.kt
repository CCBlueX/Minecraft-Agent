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
import net.ccbluex.agent.navigation.strafeImpulse
import net.ccbluex.agent.natives.RunResult
import net.ccbluex.agent.simulation.PlayerMotion

/**
 * One tick of a run: the yaw, whether the player sprints forward, its side key, 1 for left and -1 for right, whether
 * it jumps or sneaks, and where it is after it.
 *
 * @agent claude-opus-5-6
 */
public class Tick internal constructor(
    public val yRot: Float,
    public val isForward: Boolean,
    public val strafe: Int,
    public val isJumping: Boolean,
    public val isSneaking: Boolean,
    public val position: Vec3,
) {

    internal val forward: Int
        get() = if (isForward) 1 else 0
}

/**
 * A way to the goal worked out to the tick.
 *
 * @agent claude-opus-5-6
 */
public class Run private constructor(
    /**
     * The start and where each hop ends.
     */
    public val points: List<Vec3>,
    public val ticks: List<Tick>,

    /**
     * How many [ticks] it takes to each of the [points].
     */
    private val arrivals: List<Int>,

    /**
     * The hops the search in Kotlin made it of, to go on from.
     */
    internal val landings: List<Landing> = emptyList(),
) {

    /**
     * The points the player is not at yet before tick [next].
     */
    internal fun pointsAfter(next: Int): List<Vec3> = points.filterIndexed { index, _ -> arrivals[index] > next }

    /**
     * Whether the keys from tick [next] on still take [motion] along this run.
     */
    internal fun canFollow(motion: PlayerMotion, next: Int): Boolean {
        val ahead = ticks.subList(next, minOf(next + AHEAD, ticks.size))
        ahead.forEach { motion.tick(it.yRot, it.forward, it.strafe, it.isJumping, it.isForward, it.isSneaking) }
        return motion.position.closerThan(ahead.last().position, MAX_DRIFT)
    }

    internal companion object {
        private const val AHEAD = 40
        private const val MAX_DRIFT = 0.5

        /**
         * The run that ends with [end].
         */
        fun to(end: Landing): Run {
            val landings = generateSequence(end) { it.from }.toList().asReversed()
            val ticks = landings.zipWithNext().flatMap { (from, to) ->
                val runner = from.runner.copy()
                List(to.tick - from.tick) { tick ->
                    runner.tick(to.hop, tick)
                    Tick(
                        runner.yRot, to.hop.isForward(tick), runner.strafe, runner.isJumping, runner.isSneaking,
                        runner.motion.position,
                    )
                }
            }
            return Run(landings.map { it.position }, ticks, landings.map { it.tick }, landings)
        }

        /**
         * The run from [start] the library found.
         */
        fun from(start: Vec3, run: RunResult): Run {
            val ticks = run.inputs.zip(run.path) { (keys, yRot), player ->
                Tick(yRot, keys.forward, keys.strafeImpulse, keys.jump, keys.shift, player.pos)
            }
            val landed = run.path.indices.filter { index ->
                index == run.path.lastIndex || index > 0 && run.path[index].onGround && !run.path[index - 1].onGround
            }
            return Run(listOf(start) + landed.map { ticks[it].position }, ticks, listOf(0) + landed.map { it + 1 })
        }
    }
}
