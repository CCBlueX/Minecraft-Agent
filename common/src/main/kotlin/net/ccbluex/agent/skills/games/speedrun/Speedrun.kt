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

import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.navigation.PlaceableBlocks
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.danger.Dangers
import net.ccbluex.agent.skills.danger.digHeadFree
import net.ccbluex.agent.skills.danger.escapeLava
import net.ccbluex.agent.skills.danger.isBuried
import net.ccbluex.agent.skills.danger.isInLava
import net.ccbluex.agent.skills.danger.recover
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.skills.nether.tickNetherDefense
import net.ccbluex.agent.skills.voidrescue.isFallingFar
import net.ccbluex.agent.skills.voidrescue.landInWater
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import org.slf4j.LoggerFactory

/**
 * When a run was in [split], in ticks of the agent.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SplitTiming(
    public val split: SpeedrunSplit,
    public val startTick: Long,
    public val endTick: Long,
) {
    public val durationTicks: Long
        get() = endTick - startTick
}

/**
 * Plays Minecraft from spawn to the dead Ender Dragon: asks the planner for the next goal, plays it, and drops goals
 * that come to nothing. The round is over once the dragon is beaten, the player died, the time is up or no goal is
 * left.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Speedrun @JvmOverloads constructor(
    private val options: SpeedrunOptions = SpeedrunOptions(),
    private val listener: SpeedrunListener = SpeedrunListener.NONE,
) : GameMode {

    private val scope = TickScope(LoggerFactory.getLogger("Agent/Speedrun"))
    private val dangers = Dangers()
    private val limits = GoalLimits(options.maxAttempts, options.maxGoalTicks)
    private val timings = ArrayList<SplitTiming>()
    private var startedAt = NOT_STARTED
    private var splitStartedAt = 0L
    private var movedAt = 0L
    private var view: SpeedrunSenses? = null
    private var nextRecovery = 0L
    private var placeable: PlaceableBlocks? = null
    private var playing: Job? = null
    private var recovery: Job? = null
    private var isEscaping = false

    /**
     * Whether the run is over, won or lost.
     */
    public var isOver: Boolean = false
        private set

    /**
     * Whether the Ender Dragon is dead and the player back from the End.
     */
    public var isComplete: Boolean = false
        private set

    public var currentSplit: SpeedrunSplit = SpeedrunSplit.OVERWORLD_GEAR
        private set

    /**
     * The splits that ended, in the order they were played.
     */
    public val splitTimings: List<SplitTiming>
        get() = timings.toList()

    override val name: String
        get() = "Speedrun"

    override val phase: String
        get() = currentSplit.name

    override var goal: String? = null
        private set

    override fun tick(agent: Agent) {
        if (isOver) return
        if (startedAt == NOT_STARTED) {
            startedAt = agent.ticks
            splitStartedAt = agent.ticks
            agent.listener.phase(phase)
            placeable = agent.navigator.options.placeableBlocks
            agent.navigator.options = agent.navigator.options.copy(placeableBlocks = PlaceableBlocks.WITHOUT_WOOD)
            playing = scope.launch { play(agent) }
        }
        when {
            !agent.body.player.isAlive -> end(agent, false, "died")
            agent.ticks - startedAt >= options.maxRunTicks -> end(agent, false, "out of time")
            isInLava(agent.body.player) && !isEscaping -> {
                recovery = interrupt(agent, isEscape = true) { agent.escapeLava() }
            }
            isBuried(agent.body.player) && !isEscaping -> {
                recovery = interrupt(agent, isEscape = true) { agent.digHeadFree() }
            }
            recovery?.isActive == true -> if (isEscaping || !dangers.tick(agent, sheltered = true)) scope.tick()
            isBeaten(agent) -> {
                recovery = interrupt(agent) {
                    val isStarving = agent.recover() && agent.body.player.health <= BEATEN_HEALTH
                    nextRecovery = agent.ticks + if (isStarving) RECOVERY_PAUSE else RECOVERY_RETRY
                }
            }
            agent.body.level.dimension() != Level.END && dangers.tick(agent, sheltered = false) -> Unit
            else -> scope.tick()
        }
    }

    private fun isBeaten(agent: Agent): Boolean {
        val player = agent.body.player
        val isLosing = dangers.inSight >= GROUP || dangers.isShotAt || player.health <= DYING_HEALTH ||
            player.health <= BEATEN_HEALTH && dangers.inSight != 1
        val dimension = agent.body.level.dimension()
        val isInDanger = player.hurtTime > 0 || dangers.threat != null || dimension == Level.NETHER
        return isLosing && isInDanger && player.onGround() && !player.isInWater && agent.ticks >= nextRecovery &&
            dimension != Level.END
    }

    private fun interrupt(agent: Agent, isEscape: Boolean = false, rescue: suspend () -> Unit): Job {
        agent.skills.fight?.disengage()
        agent.navigator.stop()
        playing?.cancel()
        recovery?.cancel()
        isEscaping = isEscape
        return scope.launch {
            rescue()
            isEscaping = false
            playing = scope.launch { play(agent) }
        }
    }

    override fun stop(agent: Agent) {
        if (startedAt != NOT_STARTED && !isOver && !agent.body.player.isAlive) end(agent, false, "died")
        scope.cancel()
        placeable?.let { agent.navigator.options = agent.navigator.options.copy(placeableBlocks = it) }
        agent.skills.fight?.disengage()
    }

    private suspend fun play(agent: Agent) {
        val senses = view ?: SpeedrunSenses(agent, options).also { view = it }
        val skills = SpeedrunSkills(agent, options, senses)
        while (true) {
            if (handleReflexes(agent)) {
                waitTicks(1)
                continue
            }
            val state = senses.read { isOpen(agent, it) }
            val step = options.planner.plan(state).firstOrNull { isOpen(agent, it.goal) }
            if (step == null) return end(agent, false, "no goal left")
            enter(agent, step.split)
            if (step.goal == SpeedrunGoal.Done) return end(agent, true, "dragon beaten")
            goal = step.goal.label
            listener.goalStarted(step.goal)
            val result = attempt(agent, skills, step)
            val isProgress = result == GoalResult.Reached && senses.read { true }.items != state.items
            val reason = limits.count(
                step.goal, result, (agent.ticks - movedAt).toInt(), isProgress,
                state.dimension, agent.body.player.position(),
            )
            if (reason != null) {
                agent.listener.step("dropped ${step.goal.label}: $reason")
                listener.goalDropped(step.goal, reason)
            }
            waitTicks(1)
        }
    }

    private fun isOpen(agent: Agent, goal: SpeedrunGoal): Boolean =
        limits.allows(goal, agent.body.level.dimension(), agent.body.player.position())

    private suspend fun attempt(
        agent: Agent,
        skills: SpeedrunSkills,
        step: SpeedrunStep,
    ): GoalResult = supervisorScope {
        val attempt = async { options.skills[step.split]?.play(agent, step.goal) ?: skills.play(step.goal) }
        val player = agent.body.player
        var from = player.position()
        movedAt = agent.ticks
        tickUntil {
            if (player.position().distanceTo(from) > NEW_GROUND) {
                from = player.position()
                movedAt = agent.ticks
            }
            attempt.isCompleted || agent.ticks - movedAt >= options.maxGoalTicks
        }
        if (!attempt.isCompleted) {
            attempt.cancelAndJoin()
            agent.navigator.stop()
            return@supervisorScope GoalResult.Failed("took too long")
        }
        val error = attempt.getCompletionExceptionOrNull() ?: return@supervisorScope attempt.await()
        agent.logger.warn("{} failed", step.goal.label, error)
        GoalResult.Failed(error.toString())
    }

    private suspend fun handleReflexes(agent: Agent): Boolean = when (agent.body.level.dimension()) {
        Level.NETHER -> agent.tickNetherDefense()
        Level.END -> agent.skills.voidRescue?.isRescuing == true ||
            isFallingFar(agent.body.player) && agent.landInWater()
        else -> false
    }

    private fun enter(agent: Agent, next: SpeedrunSplit) {
        if (currentSplit == next) return
        endSplit(agent)
        currentSplit = next
        agent.listener.phase(next.name)
    }

    private fun endSplit(agent: Agent) {
        val timing = SplitTiming(currentSplit, splitStartedAt, agent.ticks)
        timings += timing
        splitStartedAt = agent.ticks
        listener.splitEnded(timing)
    }

    private fun end(agent: Agent, won: Boolean, reason: String) {
        if (isOver) return
        isOver = true
        isComplete = won
        endSplit(agent)
        agent.listener.step("the run is over: $reason")
        agent.navigator.stop()
        agent.listener.roundEnded(won)
    }

    private companion object {
        const val NOT_STARTED = -1L
        const val BEATEN_HEALTH = 12f
        const val DYING_HEALTH = 6f
        const val GROUP = 3
        const val NEW_GROUND = 32.0
        const val RECOVERY_PAUSE = 300
        const val RECOVERY_RETRY = 20
    }
}
