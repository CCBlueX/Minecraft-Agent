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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dragon.DragonFightOptions
import net.ccbluex.agent.tick.tickUntil

/**
 * How a [Speedrun] is played. [planner] orders the goals and [structures] tells it of places it cannot see. A goal is
 * dropped for a while after [maxAttempts] failures or [maxGoalTicks] on
 * the same ground with nothing to show.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class SpeedrunOptions @JvmOverloads constructor(
    public val maxRunTicks: Int = 36_000,
    public val maxGoalTicks: Int = 6_000,
    public val maxAttempts: Int = 3,
    public val planner: SpeedrunPlanner = SpeedrunPlanner.ANY_PERCENT,
    public val structures: StructureLocator = StructureLocator.NONE,
    public val skills: Map<SpeedrunSplit, SpeedrunSkill> = emptyMap(),
    public val dragonOptions: DragonFightOptions = DragonFightOptions(preferZeroCycle = true),
) {

    public fun withPlanner(planner: SpeedrunPlanner): SpeedrunOptions = copy(planner = planner)

    public fun withStructures(structures: StructureLocator): SpeedrunOptions = copy(structures = structures)

    /**
     * Plays every goal of [split] with [skill] instead of the built-in one.
     */
    public fun withSkill(split: SpeedrunSplit, skill: SpeedrunSkill): SpeedrunOptions =
        copy(skills = skills + (split to skill))

    /**
     * [withSkill] for a skill that is asked every tick.
     */
    public fun withTickedSkill(split: SpeedrunSplit, skill: TickedSpeedrunSkill): SpeedrunOptions =
        withSkill(split) { agent, goal ->
            var result: GoalResult? = null
            tickUntil {
                result = skill.tick(agent, goal)
                result != null
            }
            result ?: GoalResult.Failed("no result")
        }
}

/**
 * Plays the goals of a split in place of the built-in skills.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public fun interface SpeedrunSkill {

    public suspend fun play(agent: Agent, goal: SpeedrunGoal): GoalResult
}

/**
 * A [SpeedrunSkill] without suspend functions.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public fun interface TickedSpeedrunSkill {

    /**
     * Called every tick while the run is at [goal]; how it ended, or null to go on.
     */
    public fun tick(agent: Agent, goal: SpeedrunGoal): GoalResult?
}

/**
 * Hears how a run goes; every method is optional and called on the ticking thread.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public interface SpeedrunListener {

    public fun goalStarted(goal: SpeedrunGoal) {}

    /**
     * The run lets go of [goal] until it is somewhere else, or for good when it is a place.
     */
    public fun goalDropped(goal: SpeedrunGoal, reason: String) {}

    public fun splitEnded(timing: SplitTiming) {}

    public companion object {
        @JvmField
        public val NONE: SpeedrunListener = object : SpeedrunListener {}
    }
}
