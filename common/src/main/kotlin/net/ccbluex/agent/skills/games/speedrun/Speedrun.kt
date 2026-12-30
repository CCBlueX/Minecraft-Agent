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

import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.danger.Dangers
import net.ccbluex.agent.skills.dragon.DragonFightOptions
import net.ccbluex.agent.skills.dragon.EndRecovery
import net.ccbluex.agent.skills.dragon.recoverFromDragonKnockback
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.skills.nether.NetherRegion
import net.ccbluex.agent.skills.nether.tickNetherDefense
import net.ccbluex.agent.skills.speedrun.SpeedrunGoal
import net.ccbluex.agent.skills.speedrun.SpeedrunPlanner
import net.ccbluex.agent.skills.speedrun.SpeedrunSplit
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import org.slf4j.LoggerFactory
import java.util.function.Consumer

/**
 * Result returned after executing one planned [SpeedrunGoal].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal data class GoalOutcome(
    val estimate: StrongholdEstimate? = null,
    val dragonBeaten: Boolean = false,
)

/**
 * Recorded tick timing for one completed or active [SpeedrunSplit].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SplitTiming(
    public val split: SpeedrunSplit,
    public val startTick: Long,
    public val endTick: Long?,
) {
    /**
     * Elapsed ticks spent in this split once [endTick] is known, else 0.
     */
    public val durationTicks: Long
        get() = endTick?.let { (it - startTick).coerceAtLeast(0L) } ?: 0L
}

/**
 * Tuning options for the full end-to-end [Speedrun] game mode.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SpeedrunOptions(
    public val dragonOptions: DragonFightOptions = DragonFightOptions(),
    public val useNetherBlindTravel: Boolean = true,
    public val enableVillageShortcut: Boolean = true,
    public val maxRunTicks: Long = 36000L,
    public val enableBuriedTreasureShortcut: Boolean = true,
    public val enableZeroCycle: Boolean = true,
)

/**
 * Full end-to-end Any% Minecraft speedrun [GameMode]: continuously senses inventory and world structures, queries
 * [SpeedrunPlanner] for the shortest next split action (village/chest opening, inline lava-pool portal cast, Nether
 * fortress/bastion search, blaze hunt, piglin bartering, Nether `/8` blind travel, two-throw stronghold triangulation,
 * safe 2x1 descent, corridor search, spawner neutralization, End portal activation, and one-cycle Ender Dragon fight),
 * and emits live split-timing telemetry through [splitTimings] and [onSplit].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class Speedrun @JvmOverloads constructor(
    private val options: SpeedrunOptions = SpeedrunOptions(),
    private val onSplit: Consumer<SplitTiming>? = null,
) : GameMode {

    private val scope = TickScope(LoggerFactory.getLogger("Agent/Speedrun"))
    private val dangers = Dangers()
    private val timings = ArrayList<SplitTiming>()
    private var started = false
    private var activeSplit: SpeedrunSplit? = null
    private var activeStartTick = 0L
    private var strongholdEstimate: StrongholdEstimate? = null
    private var dragonBeaten = false
    private val excludedFortressRegions = HashSet<NetherRegion>()
    private val excludedBastionRegions = HashSet<NetherRegion>()

    override val name: String
        get() = "Speedrun"

    override var phase: String = SpeedrunSplit.OVERWORLD_GEAR.name
        private set

    override var goal: String? = null
        private set

    /**
     * Current speedrun split being executed.
     */
    public val currentSplit: SpeedrunSplit
        get() = activeSplit ?: SpeedrunSplit.OVERWORLD_GEAR

    /**
     * Whether the Ender Dragon has been defeated and the return portal entered.
     */
    public val isComplete: Boolean
        get() = dragonBeaten

    /**
     * Snapshot of recorded split timings in execution order.
     */
    public val splitTimings: List<SplitTiming>
        get() = timings.toList()

    override fun tick(agent: Agent) {
        if (!started) {
            started = true
            scope.launch { play(agent) }
        }
        scope.tick()
    }

    override fun stop(agent: Agent) {
        scope.cancel()
        agent.skills.fight?.disengage()
    }

    private suspend fun play(agent: Agent) {
        val runStart = agent.ticks
        while (agent.body.player.isAlive && !dragonBeaten && agent.ticks - runStart < options.maxRunTicks) {
            if (handleReflexes(agent)) {
                waitTicks(1)
                continue
            }
            val state = senseSpeedrunState(
                agent = agent,
                options = options,
                estimate = strongholdEstimate,
                dragonBeaten = dragonBeaten,
                excludedFortressRegions = excludedFortressRegions,
                excludedBastionRegions = excludedBastionRegions,
            )
            val step = SpeedrunPlanner.plan(state)
            enterSplit(agent, step.split)
            goal = describeGoal(step.goal)
            if (step.goal == SpeedrunGoal.Done) {
                completeRun(agent)
                return
            }
            val outcome = executeSpeedrunGoal(
                agent = agent,
                goal = step.goal,
                options = options,
                estimate = strongholdEstimate,
                excludedFortressRegions = excludedFortressRegions,
                excludedBastionRegions = excludedBastionRegions,
            )
            outcome.estimate?.let { strongholdEstimate = it }
            if (outcome.dragonBeaten) {
                completeRun(agent)
                return
            }
            waitTicks(1)
        }
    }

    private fun completeRun(agent: Agent) {
        enterSplit(agent, SpeedrunSplit.COMPLETE)
        finishActiveSplit(agent.ticks)
        dragonBeaten = true
        agent.listener.roundEnded(true)
    }

    private suspend fun handleReflexes(agent: Agent): Boolean {
        val dim = agent.body.level.dimension()
        if (dim == Level.NETHER && agent.tickNetherDefense()) return true
        if (dim == Level.END && EndRecovery.isDangerousFall(agent.body.player, agent.body.level)) {
            agent.recoverFromDragonKnockback()
            return true
        }
        if (dim == Level.OVERWORLD && dangers.tick(agent, sheltered = false)) return true
        return false
    }

    private fun enterSplit(agent: Agent, next: SpeedrunSplit) {
        if (activeSplit == next) return
        if (activeSplit != null) finishActiveSplit(agent.ticks)
        activeSplit = next
        activeStartTick = agent.ticks
        phase = next.name
        agent.listener.phase(next.name)
    }

    private fun finishActiveSplit(now: Long) {
        val split = activeSplit ?: return
        val record = SplitTiming(split, activeStartTick, now)
        timings += record
        onSplit?.accept(record)
    }
}
