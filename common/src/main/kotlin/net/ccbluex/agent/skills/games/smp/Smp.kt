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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.skills.games.RoundSenses
import net.ccbluex.agent.world.entity.Entity

/**
 * Operational counters recorded by [Smp] across a session.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Metrics @JvmOverloads constructor(
    public val teleportsCompleted: Int = 0,
    public val teleportsAborted: Int = 0,
    public val blockedCommandsPrevented: Int = 0,
    public val flipsExecuted: Int = 0,
    public val itemsSold: Int = 0,
    public val itemsBought: Int = 0,
    public val itemsStashed: Int = 0,
)

/**
 * Extended SMP counters for survival, heart-economy and co-op operations.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SurvivalMetrics @JvmOverloads constructor(
    public val baseBuilt: Boolean = false,
    public val heartsWithdrawn: Int = 0,
    public val gravesRecovered: Int = 0,
    public val tpaTrapsDenied: Int = 0,
    public val cropsHarvested: Int = 0,
    public val totemsRestocked: Int = 0,
    public val basesEvacuated: Int = 0,
)

/**
 * Live menu scanning, active auction listing and crop-processing counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MarketMetrics @JvmOverloads constructor(
    public val menuScansCompleted: Int = 0,
    public val menuPagesScanned: Int = 0,
    public val auctionsListed: Int = 0,
    public val kelpDried: Int = 0,
)

/**
 * Server-agnostic SMP [GameMode] driven on a [net.ccbluex.agent.tick.TickScope]: handles combat-tag survival and PvP
 * disengagement, warmup-disciplined teleports, concealed underground base and stash building, multi-page GUI economy
 * trading (direct sales with category multipliers, buy-order fulfillment, order flipping, gear upgrades), heart-risk
 * discipline and co-op grave recovery.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class Smp @JvmOverloads constructor(
    private val smpSenses: Senses,
    private val options: Options = Options(),
    private val initialStash: StashState = StashState(),
) : GameMode {

    private var session: Session? = null

    override val name: String
        get() = "SMP"

    override val phase: String
        get() = session?.phase ?: "Waiting"

    override val goal: String?
        get() = session?.goal

    override val senses: RoundSenses
        get() = smpSenses

    /**
     * Snapshot of economy and teleport metrics recorded so far.
     */
    public val metrics: Metrics
        get() = session?.metrics() ?: Metrics()

    /**
     * Snapshot of base, heart-economy, grave, totem-restock and evacuation metrics recorded so far.
     */
    public val survivalMetrics: SurvivalMetrics
        get() = session?.survivalMetrics() ?: SurvivalMetrics()

    /**
     * Snapshot of live menu scanning, auction listing and crop-drying metrics recorded so far.
     */
    public val marketMetrics: MarketMetrics
        get() = session?.marketMetrics() ?: MarketMetrics()

    /**
     * Number of modern PvP burst hazards (crystals, charged anchors or diving mace threats) evaded so far.
     */
    public val hazardsEvaded: Int
        get() = session?.hazardsEvaded ?: 0

    /**
     * Current concealed base and stash state, if any.
     */
    public val stash: StashState
        get() = session?.stashState ?: StashState()

    override fun tick(agent: Agent) {
        val current = session?.takeIf { it.agent === agent }
            ?: Session(agent, smpSenses, options, initialStash).also { session = it }
        current.tick()
    }

    override fun damaged(agent: Agent, attacker: Entity?) {
        session?.damaged(attacker)
    }

    override fun stop(agent: Agent) {
        session?.stop()
        session = null
    }
}
