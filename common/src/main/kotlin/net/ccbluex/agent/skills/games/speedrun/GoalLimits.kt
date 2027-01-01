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
package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.Vec3

/**
 * Counts what each goal costs and drops one that failed [maxAttempts] times in a row or took [maxTicks] with nothing
 * to show, until the player is somewhere else: [RETRY_DISTANCE] blocks on or in another dimension. A
 * [SpeedrunGoal.Place] is done after one visit, whatever came of it.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal class GoalLimits(private val maxAttempts: Int, private val maxTicks: Int) {

    private class Tally(var failures: Int = 0, var ticks: Int = 0)

    private class Spot(val dimension: String, val position: Vec3)

    private val tallies = HashMap<Any, Tally>()
    private val dropped = HashMap<Any, Spot>()
    private val visited = ArrayList<SpeedrunGoal.Place>()

    fun allows(goal: SpeedrunGoal, dimension: String, position: Vec3): Boolean {
        if (goal is SpeedrunGoal.Place && visited.any { it::class == goal::class && it.isNear(goal) }) return false
        val spot = dropped[goal.key] ?: return true
        if (spot.dimension == dimension && spot.position.distanceTo(position) < RETRY_DISTANCE) return false
        dropped -= goal.key
        return true
    }

    /**
     * Counts an attempt at [goal] that took [ticks]; why the goal is dropped now, or null when it is not.
     */
    fun count(
        goal: SpeedrunGoal,
        result: GoalResult,
        ticks: Int,
        isProgress: Boolean,
        dimension: String,
        position: Vec3,
    ): String? {
        if (goal is SpeedrunGoal.Place) {
            visited += goal
            return (result as? GoalResult.Failed)?.reason
        }
        if (isProgress) {
            tallies -= goal.key
            return null
        }
        val tally = tallies.getOrPut(goal.key, ::Tally)
        tally.ticks += ticks
        tally.failures = if (result is GoalResult.Failed) tally.failures + 1 else 0
        val reason = when {
            result is GoalResult.Failed && tally.failures >= maxAttempts -> result.reason
            tally.ticks >= maxTicks -> "nothing to show after ${tally.ticks} ticks"
            else -> return null
        }
        tallies -= goal.key
        dropped[goal.key] = Spot(dimension, position)
        return reason
    }

    private fun SpeedrunGoal.Place.isNear(other: SpeedrunGoal.Place): Boolean =
        at.distSqr(other.at) <= spacing.toDouble() * spacing

    private companion object {
        const val RETRY_DISTANCE = 32.0
    }
}
