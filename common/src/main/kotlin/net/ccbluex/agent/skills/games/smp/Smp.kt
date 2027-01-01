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
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.world.entity.Entity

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
    private val statusRules: StatusRules = sampleRules,
    private val restock: RestockOptions = RestockOptions(),
    private val party: PartyOptions = PartyOptions(),
    private val kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
) : GameMode {

    private var session: Session? = null
    private var fairValueOptions: FairValueOptions = FairValueOptions()
    private var snapshotStore: SmpSnapshotStore? = null
    private var checkpointOptions: SnapshotCheckpointOptions = SnapshotCheckpointOptions()
    private var marketLedger: PartyMarketLedger? = null
    private var brewOptions: BrewOptions = BrewOptions.DISABLED
    private var villagerOptions: VillagerOptions = VillagerOptions.DISABLED
    private var anvilOptions: AnvilOptions = AnvilOptions.DISABLED
    private var smithingOptions: SmithingOptions = SmithingOptions.DISABLED
    private var enchantingOptions: EnchantingOptions = EnchantingOptions.DISABLED
    private var grindstoneOptions: GrindstoneOptions = GrindstoneOptions.DISABLED
    private var netheriteCraftOptions: NetheriteCraftOptions = NetheriteCraftOptions.DISABLED
    private var stasisOptions: StasisOptions = StasisOptions.DISABLED
    private var pendingSnapshot: SmpSnapshot? = null
    private val pendingEvents = ArrayDeque<ServerEvent>()
    private var board: List<String> = emptyList()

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
     */
    public val defenseMetrics: DefenseMetrics
        get() = session?.defenseMetrics() ?: DefenseMetrics()

    /**
     * Snapshot of farm-expansion, overflow-stashing, profit-chain and status-parser counters.
     */
    public val growthMetrics: GrowthMetrics
        get() = session?.growthMetrics() ?: GrowthMetrics()

    /**
     * Snapshot of active auction-slot tracking, repricing, floor-reclaim and buy-order counters.
     */
    public val auctionMetrics: AuctionMetrics
        get() = session?.auctionMetrics() ?: AuctionMetrics()

    /**
     * Snapshot of co-op party TPA filtering, shared-chest handoff and raid-callout counters.
     */
    public val partyMetrics: PartyMetrics
        get() = session?.partyMetrics() ?: PartyMetrics()

    /**
     * Snapshot of fair-value `/ah` sniping and spoof-bait rejection counters.
     */
    public val snipeMetrics: SnipeMetrics
        get() = session?.snipeMetrics() ?: SnipeMetrics()

    /**
     * Snapshot of auto-smelter collection, refueling, kit renewal and under-kitted disengagement counters.
     */
    public val renewalMetrics: RenewalMetrics
        get() = session?.renewalMetrics() ?: RenewalMetrics()

    /**
     * Snapshot of multi-dimension portal-escape, resource-loop and cross-item arbitrage counters.
     */
    public val dimensionMetrics: DimensionMetrics
        get() = session?.dimensionMetrics() ?: DimensionMetrics()

    /**
     * Current concealed base and stash state in the active dimension, if any.
     */
    public val stash: StashState
        get() = session?.activeStash() ?: pendingSnapshot?.stash?.stash ?: initialStash

    /**
     * Saved concealed base and stash state for [dimensionId], or null when none is recorded in that dimension.
     */
    public fun stashIn(dimensionId: String): StashState? =
        session?.stashIn(dimensionId)
            ?: pendingSnapshot?.stash?.stashFor(dimensionId)
            ?: initialStash.takeIf { it.dimensionId == dimensionId && (it.home != null || it.chest != null) }

    /**
     * Attaches a shared [PartyMarketLedger] so co-op teammates share fair-value baselines, raced-listing blacklists,
     * listing reservations and team-wide bankroll exposure caps.
     */
    public fun withMarketLedger(ledger: PartyMarketLedger): Smp = apply { marketLedger = ledger }

    /**
     * Enables autonomous potion-brewing stand cycles (Fire Resistance, Strength, Speed + splash/modifiers) using
     * farmed and Nether-gathered reagents.
     */
    public fun withBrewing(options: BrewOptions): Smp = apply { brewOptions = options }

    /**
     * Enables autonomous villager trading-hall loops for emerald generation and discounted enchanted books/gear.
     */
    public fun withVillagerHall(options: VillagerOptions): Smp = apply { villagerOptions = options }

    /**
     * Enables autonomous anvil book-enchanting and gear-repair loops using carried XP levels.
     */
    public fun withAnvilUpgrade(options: AnvilOptions): Smp = apply { anvilOptions = options }

    /**
     * Enables autonomous Smithing Table diamond-to-Netherite gear upgrades.
     */
    public fun withSmithingUpgrade(options: SmithingOptions): Smp = apply { smithingOptions = options }

    /**
     * Enables autonomous Enchanting Table lapis bootstrapping for unenchanted gear.
     */
    public fun withEnchantingLoop(options: EnchantingOptions): Smp = apply { enchantingOptions = options }

    /**
     * Enables autonomous Grindstone disenchanting of trash gear to recycle XP levels.
     */
    public fun withGrindstone(options: GrindstoneOptions): Smp = apply { grindstoneOptions = options }

    /**
     * Enables autonomous Netherite ingot crafting and upgrade template duplication (`1 -> 2`).
     */
    public fun withNetheriteCrafting(options: NetheriteCraftOptions): Smp = apply { netheriteCraftOptions = options }

    /**
     * Enables Ender-Pearl stasis-chamber rescue triggering and team SOS alerts.
     */
    public fun withStasisRescue(options: StasisOptions): Smp = apply { stasisOptions = options }

    /**
     * Ticks elapsed in the active session (0 before first tick).
     */
    public val ticksElapsed: Long
        get() = session?.ticks ?: pendingSnapshot?.savedAtTicks ?: 0L

    /**
     * Current observed primary currency balance from live feedback or economy senses.
     */
    public val currentBalance: Double
        get() = session?.effectiveEconomy()?.balance
            ?: pendingSnapshot?.market?.liveBalance
            ?: smpSenses.economy?.balance
            ?: 0.0

    /**
     * Active dimension identifier of this SMP session.
     */
    public val activeDimension: String
        get() = session?.currentDimension() ?: pendingSnapshot?.stash?.dimensionId ?: initialStash.dimensionId

    /**
     * Current catalog of tracked backup PvP kit, commodity and valuables shulker boxes.
     */
    public fun shulkerCatalog(): List<ShulkerEntry> =
        session?.upgrades?.shulkerCatalog?.snapshot() ?: pendingSnapshot?.shulkerCatalog.orEmpty()

    /**
     * Realized `$/min` throughput report recorded for [kind] in the active session, or null if not yet run.
     */
    public fun farmYieldReport(kind: FarmSourceKind): FarmYieldReport? =
        session?.farmRanker?.report(kind) ?: pendingSnapshot?.farmYields?.firstOrNull { it.kind == kind }

    /**
     * Configures rolling fair-value and spoof-protection parameters for this [Smp] instance before ticking.
     */
    public fun withFairValue(options: FairValueOptions): Smp = apply { fairValueOptions = options }

    /**
     * Attaches an atomic [SmpSnapshotStore] with `.bak` fallback for automatic checkpointing on evacuation, sales,
     * dimension switches, periodic intervals and [stop]; immediately queues any existing valid snapshot for restore.
     */
    @JvmOverloads
    public fun withSnapshotStore(
        store: SmpSnapshotStore,
        checkpoint: SnapshotCheckpointOptions = SnapshotCheckpointOptions(),
    ): Smp {
        snapshotStore = store
        checkpointOptions = checkpoint
        store.load()?.let(::restore)
        return this
    }

    /**
     * Persists the current session snapshot into the attached [SmpSnapshotStore]; returns false when no store is
     * attached or writing fails.
     */
    public fun saveSnapshot(): Boolean = snapshotStore?.save(snapshot()) == true

    /**
     * Loads the latest valid snapshot from the attached [SmpSnapshotStore] (falling back to `.bak` on corruption) and
     * restores it into this [Smp] instance; returns true when restored.
     */
    public fun restoreSnapshot(): Boolean = snapshotStore?.restoreInto(this) == true

    /**
     * Captures an immutable [SmpSnapshot] of session state (vault coordinates, compromised bases, active `/ah` slots,
     * partial buy orders, learned fair-value baselines and party roster) for reconnect-resilient persistence.
     */
    public fun snapshot(): SmpSnapshot = session?.snapshot()
        ?: pendingSnapshot
        ?: SmpSnapshot(
            stash = StashSnapshot(
                stash = initialStash,
                serverHome = smpSenses.serverHome,
                dimensionId = initialStash.dimensionId,
                dimensionStashes = if (initialStash.home != null || initialStash.chest != null) {
                    mapOf(initialStash.dimensionId to initialStash)
                } else {
                    emptyMap()
                },
            ),
            party = PartySnapshot(
                role = party.role,
                trustedTeammates = party.trustedTeammates,
                sharedChest = party.sharedChest,
            ),
        )

    /**
     * Restores [snapshot] into the active session (or queues it to apply before the first [tick]), resuming active
     * `/ah` slots, partial buy-order remainders, vault coordinates, fair-value baselines and party roster cleanly.
     */
    public fun restore(snapshot: SmpSnapshot) {
        val current = session
        if (current != null) current.restore(snapshot) else pendingSnapshot = snapshot
    }

    /**
     * Takes a line the server itself wrote. A line that [StatusRules] knows as player chat goes to [onPlayerChat].
     *
     * @agent claude-opus-5-6
     */
    public fun onServerMessage(text: String): List<ServerEvent> {
        val chat = statusRules.chatIn(text) ?: return accept(statusRules.parse(text))
        return onPlayerChat(chat.sender, chat.text)
    }

    /**
     * Takes what the player [sender] wrote. Only a warning of a trusted teammate has an effect.
     *
     * @agent claude-opus-5-6
     */
    public fun onPlayerChat(sender: String, text: String): List<ServerEvent> {
        if (!party.isTrusted(sender)) return emptyList()
        return accept(statusRules.parseChat(StatusRules.PlayerChat(sender, text)))
    }

    /**
     * Takes the text above the hotbar.
     *
     * @agent claude-opus-5-6
     */
    public fun onActionBar(text: String): List<ServerEvent> = accept(statusRules.parseBoard(listOf(text)))

    /**
     * Takes the lines of the sidebar; the same lines again change nothing.
     *
     * @agent claude-opus-5-6
     */
    public fun onScoreboard(lines: Collection<String>): List<ServerEvent> {
        if (lines == board) return emptyList()
        board = lines.toList()
        return accept(statusRules.parseBoard(board))
    }

    /**
     * Takes an [event] the host knows from elsewhere, such as an economy plugin.
     */
    public fun onServerEvent(event: ServerEvent) {
        val current = session
        if (current != null) current.applyServerEvent(event) else pendingEvents.addLast(event)
    }

    private fun accept(events: List<ServerEvent>): List<ServerEvent> = events.onEach(::onServerEvent)

    override fun tick(agent: Agent) {
        val current = session?.takeIf { it.agent === agent }
            ?: Session(
                agent = agent,
                senses = smpSenses,
                options = options,
                initialStash = initialStash,
                config = SessionConfig(
                    statusRules = statusRules,
                    restock = restock,
                    partyOptions = party,
                    kitRenewal = kitRenewal,
                    fairValue = fairValueOptions,
                    snapshotStore = snapshotStore,
                    checkpoint = checkpointOptions,
                    marketLedger = marketLedger,
                    brewOptions = brewOptions,
                    villagerOptions = villagerOptions,
                    anvilOptions = anvilOptions,
                    smithingOptions = smithingOptions,
                    enchantingOptions = enchantingOptions,
                    grindstoneOptions = grindstoneOptions,
                    netheriteCraftOptions = netheriteCraftOptions,
                    stasisOptions = stasisOptions,
                ),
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
        session?.checkpointNow()
        session?.stop()
        session = null
    }
}
