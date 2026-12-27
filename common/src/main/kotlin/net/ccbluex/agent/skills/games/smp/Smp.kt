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
import net.ccbluex.agent.skills.market.FairValueOptions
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
 * Live menu scanning, active auction listing, invalidation, restock and crop-processing counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MarketMetrics @JvmOverloads constructor(
    public val menuScansCompleted: Int = 0,
    public val menuPagesScanned: Int = 0,
    public val auctionsListed: Int = 0,
    public val kelpDried: Int = 0,
    public val listingsInvalidated: Int = 0,
    public val multiplierShifts: Int = 0,
    public val restocksCompleted: Int = 0,
)

/**
 * Modern PvP defense, blast-cover, shield-disable, elytra-disengage, trap-escape, buffing and shulker-evacuation
 * counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class DefenseMetrics @JvmOverloads constructor(
    public val hazardsEvaded: Int = 0,
    public val trapsEscaped: Int = 0,
    public val buffsUsed: Int = 0,
    public val shulkersEvacuated: Int = 0,
    public val blastCoversPlaced: Int = 0,
    public val shieldsDisabled: Int = 0,
    public val elytraEscapes: Int = 0,
)

/**
 * Farm-expansion, chest-overflow, multi-step profit-chain and live event-parsing counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GrowthMetrics @JvmOverloads constructor(
    public val cropsPlanted: Int = 0,
    public val overflowStashed: Int = 0,
    public val chainsExecuted: Int = 0,
    public val eventsParsed: Int = 0,
)

/**
 * Active auction-slot lifecycle, repricing, floor reclamation and buy-order counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AuctionMetrics @JvmOverloads constructor(
    public val activeSlots: Int = 0,
    public val realizedProfit: Double = 0.0,
    public val salesCompleted: Int = 0,
    public val auctionsRepriced: Int = 0,
    public val auctionsReclaimed: Int = 0,
    public val ordersPosted: Int = 0,
    public val partialOrdersActive: Int = 0,
)

/**
 * Co-op party TPA security, shared-chest handoff and raid-callout counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PartyMetrics @JvmOverloads constructor(
    public val tpaAccepted: Int = 0,
    public val tpaDenied: Int = 0,
    public val tpaExpired: Int = 0,
    public val sharedDeposited: Int = 0,
    public val sharedPulled: Int = 0,
    public val consumablesStocked: Int = 0,
    public val teamAlertsSent: Int = 0,
)

/**
 * Fair-value `/ah` sniping and spoof-bait rejection counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SnipeMetrics @JvmOverloads constructor(
    public val snipesExecuted: Int = 0,
    public val expectedProfit: Double = 0.0,
    public val baitListingsRejected: Int = 0,
    public val trackedItems: Int = 0,
)

/**
 * Auto-smelter collection, refueling, combat-kit renewal and under-kitted disengagement counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class RenewalMetrics @JvmOverloads constructor(
    public val smelterItemsCollected: Int = 0,
    public val smeltersRefueled: Int = 0,
    public val kitRestoredFromStorage: Int = 0,
    public val kitItemsBought: Int = 0,
    public val underKittedFlees: Int = 0,
)

/**
 * Server-agnostic SMP [GameMode] driven on a [net.ccbluex.agent.tick.TickScope]: handles combat-tag survival and PvP
 * disengagement, warmup-disciplined teleports, concealed underground base and stash building, multi-page GUI economy
 * trading (direct sales with category multipliers, buy-order fulfillment, order flipping, fair-value sniping, gear
 * upgrades), combat-kit renewal, auto-smelter harvesting, heart-risk discipline and co-op grave recovery.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class Smp @JvmOverloads constructor(
    private val smpSenses: Senses,
    private val options: Options = Options(),
    private val initialStash: StashState = StashState(),
    private val statusRules: StatusRules = StatusRules(),
    private val restock: RestockOptions = RestockOptions(),
    private val party: PartyOptions = PartyOptions(),
    private val kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
) : GameMode {

    private var session: Session? = null
    private var fairValueOptions: FairValueOptions = FairValueOptions()
    private var pendingSnapshot: SmpSnapshot? = null
    private val pendingEvents = ArrayDeque<ServerEvent>()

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
     * Snapshot of modern PvP hazard-evasion, trap-escape, buffing and shulker-evacuation counters.
     *
     * @agent gemini-4-neon
     */
    public val defenseMetrics: DefenseMetrics
        get() = session?.defenseMetrics() ?: DefenseMetrics()

    /**
     * Snapshot of farm-expansion, overflow-stashing, profit-chain and status-parser counters.
     *
     * @agent gemini-4-neon
     */
    public val growthMetrics: GrowthMetrics
        get() = session?.growthMetrics() ?: GrowthMetrics()

    /**
     * Snapshot of active auction-slot tracking, repricing, floor-reclaim and buy-order counters.
     *
     * @agent gemini-4-neon
     */
    public val auctionMetrics: AuctionMetrics
        get() = session?.auctionMetrics() ?: AuctionMetrics()

    /**
     * Snapshot of co-op party TPA filtering, shared-chest handoff and raid-callout counters.
     *
     * @agent gemini-4-neon
     */
    public val partyMetrics: PartyMetrics
        get() = session?.partyMetrics() ?: PartyMetrics()

    /**
     * Snapshot of fair-value `/ah` sniping and spoof-bait rejection counters.
     *
     * @agent gemini-4-neon
     */
    public val snipeMetrics: SnipeMetrics
        get() = session?.snipeMetrics() ?: SnipeMetrics()

    /**
     * Snapshot of auto-smelter collection, refueling, kit renewal and under-kitted disengagement counters.
     *
     * @agent gemini-4-neon
     */
    public val renewalMetrics: RenewalMetrics
        get() = session?.renewalMetrics() ?: RenewalMetrics()

    /**
     * Current concealed base and stash state, if any.
     */
    public val stash: StashState
        get() = session?.stashState ?: pendingSnapshot?.stash?.stash ?: initialStash

    /**
     * Configures rolling fair-value and spoof-protection parameters for this [Smp] instance before ticking.
     *
     * @agent gemini-4-neon
     */
    public fun withFairValue(options: FairValueOptions): Smp {
        fairValueOptions = options
        return this
    }

    /**
     * Captures an immutable [SmpSnapshot] of session state (vault coordinates, compromised bases, active `/ah` slots,
     * partial buy orders, learned fair-value baselines and party roster) for reconnect-resilient persistence.
     *
     * @agent gemini-4-neon
     */
    public fun snapshot(): SmpSnapshot = session?.snapshot()
        ?: pendingSnapshot
        ?: SmpSnapshot(
            stash = StashSnapshot(stash = initialStash, serverHome = smpSenses.serverHome),
            party = PartySnapshot(
                role = party.role,
                trustedTeammates = party.trustedTeammates,
                sharedChest = party.sharedChest,
            ),
        )

    /**
     * Restores [snapshot] into the active session (or queues it to apply before the first [tick]), resuming active
     * `/ah` slots, partial buy-order remainders, vault coordinates, fair-value baselines and party roster cleanly.
     *
     * @agent gemini-4-neon
     */
    public fun restore(snapshot: SmpSnapshot) {
        val current = session
        if (current != null) current.restore(snapshot) else pendingSnapshot = snapshot
    }

    /**
     * Parses a raw server chat message using [statusRules], feeds every extracted [ServerEvent] into the live
     * session immediately, and returns the parsed events.
     *
     * @agent gemini-4-neon
     */
    public fun onServerMessage(text: String): List<ServerEvent> = ingestLine(text)

    /**
     * Parses a raw actionbar update using [statusRules], feeds every extracted [ServerEvent] into the live session,
     * and returns the parsed events.
     *
     * @agent gemini-4-neon
     */
    public fun onActionBar(text: String): List<ServerEvent> = ingestLine(text)

    /**
     * Parses scoreboard sidebar [lines] using [statusRules], feeds extracted [ServerEvent]s into the live session,
     * and returns the parsed events.
     *
     * @agent gemini-4-neon
     */
    public fun onScoreboard(lines: Collection<String>): List<ServerEvent> {
        val events = StatusParser.parseAll(lines, statusRules)
        for (event in events) onServerEvent(event)
        return events
    }

    /**
     * Feeds a pre-parsed [event] directly into the live session (or queues it until the first [tick]).
     *
     * @agent gemini-4-neon
     */
    public fun onServerEvent(event: ServerEvent) {
        val current = session
        if (current != null) current.applyServerEvent(event) else pendingEvents.addLast(event)
    }

    private fun ingestLine(text: String): List<ServerEvent> {
        val events = StatusParser.parseLine(text, statusRules)
        for (event in events) onServerEvent(event)
        return events
    }

    override fun tick(agent: Agent) {
        val current = session?.takeIf { it.agent === agent }
            ?: Session(
                agent = agent,
                senses = smpSenses,
                options = options,
                initialStash = initialStash,
                config = SessionConfig(statusRules, restock, party, kitRenewal, fairValueOptions),
            ).also { created ->
                session = created
                pendingSnapshot?.let { snap ->
                    created.restore(snap)
                    pendingSnapshot = null
                }
                while (pendingEvents.isNotEmpty()) created.applyServerEvent(pendingEvents.removeFirst())
            }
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
