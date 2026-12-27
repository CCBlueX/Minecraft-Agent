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
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.LevelRoundSenses
import net.ccbluex.agent.skills.games.LoadedBlocks
import net.ccbluex.agent.skills.games.RoundFacts
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Conversion
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuScanner
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import java.util.Locale
import java.util.function.Consumer
import java.util.function.LongSupplier
import java.util.function.Predicate

/**
 * Drop-in SMP host senses over a [Level]: pairs live level perception (nearby players, hostiles, crystals, charged
 * anchors, chests, furnaces/smokers, crops, hoppers and ender chests) with declarative [StatusParser] text ingestion
 * (`onChat`, `onActionBar`, `onScoreboard`, `onDeath`, `onContainerScreen`) so any client or server host can run [Smp]
 * solely by supplying its [Profile] and forwarding text/screen callbacks.
 *
 * The host calls [tick] every tick and forwards chat, actionbar, scoreboard, death and container-screen events.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class LevelSenses internal constructor(
    level: Level,
    private val facts: RoundFacts,
    public val profile: Profile,
    private val commandSink: Consumer<String>,
    private val blocks: LoadedBlocks,
    private val extras: Extras = Extras(),
) : LevelRoundSenses(level, facts), Senses {

    /**
     * Server-agnostic host configuration bundled for drop-in [LevelSenses] construction.
     *
     * @agent gemini-4-neon
     */
    public data class Profile @JvmOverloads constructor(
        public val ownName: String,
        public val commands: Commands = Commands.NONE,
        public val statusRules: StatusRules = StatusRules(),
        public val options: Options = Options(),
        public val party: PartyOptions = PartyOptions(),
        public val spawnRadius: Double = 128.0,
        public val spawnCenter: Vec3? = null,
    )

    internal class Extras(
        val baseEconomy: Economy? = null,
        val heartItem: ItemMatch? = null,
        val canModify: Predicate<BlockPos>? = null,
        val clock: LongSupplier = LongSupplier(System::currentTimeMillis),
    )

    @JvmOverloads
    public constructor(
        level: Level,
        profile: Profile,
        commandSink: Consumer<String>,
        baseEconomy: Economy? = null,
        heartItem: ItemMatch? = null,
        canModify: Predicate<BlockPos>? = null,
        clock: LongSupplier = LongSupplier(System::currentTimeMillis),
    ) : this(
        level = level,
        facts = defaultFacts(profile),
        profile = profile,
        commandSink = commandSink,
        blocks = LoadedBlocks.IN_CHUNKS,
        extras = Extras(baseEconomy, heartItem, canModify, clock),
    )

    public constructor(
        level: Level,
        facts: RoundFacts,
        profile: Profile,
        commandSink: Consumer<String>,
    ) : this(level, facts, profile, commandSink, LoadedBlocks.IN_CHUNKS)

    private val pendingLines = ArrayDeque<String>()
    private var currentScoreboard: List<String> = emptyList()
    private val scannedListings = ArrayList<Listing>()
    private val scannedOrders = ArrayList<BuyOrder>()
    private val scannedQuotes = ArrayList<SellQuote>()
    private val multipliers = LinkedHashMap<String, Double>()
    private val stackedMultipliers = LinkedHashMap<String, Double>()
    private var globalMultiplier: Double? = null
    private var parsedBalance: Double? = null
    private var parsedSecondaryBalance: Double? = null
    private var parsedCombatTagTicks: Int = 0
    private var parsedTeleportCooldownTicks: Int = 0
    private var parsedHearts: Int? = null
    private var savedHome: BlockPos? = null
    private var currentGrave: Grave? = null
    private var currentTpa: TeleportRequest? = null
    private var lastScanClockMillis: Long = -1L
    private var hasEconomySignal: Boolean = false

    /**
     * Latest entity and block perception snapshot captured from [level].
     */
    public var worldScan: WorldScan = WorldScan()
        private set

    override val commands: Commands
        get() = profile.commands

    override val spawnRadius: Double
        get() = profile.spawnRadius

    override val ownSpawn: Vec3?
        get() = profile.spawnCenter ?: super.ownSpawn ?: Vec3.atBottomCenterOf(level.respawnPos)

    override val isInSpawn: Boolean
        get() {
            val me = self ?: return false
            val center = ownSpawn ?: return false
            return spawnRadius > 0.0 && me.position().distanceTo(center) <= spawnRadius
        }

    override val serverHome: BlockPos? get() = savedHome
    override fun onHomeSet(pos: BlockPos) {
        savedHome = pos.immutable()
    }
    override val combatTagTicks: Int get() = parsedCombatTagTicks
    override val teleportCooldownTicks: Int get() = parsedTeleportCooldownTicks
    override val hearts: Int? get() = parsedHearts
    override val heartItem: ItemMatch? get() = extras.heartItem
    override val activeGrave: Grave? get() = currentGrave
    override fun onGraveCleared(grave: Grave) {
        if (currentGrave == grave) currentGrave = null
    }
    override val pendingTeleportRequest: TeleportRequest? get() = currentTpa
    override fun onTeleportRequestHandled(request: TeleportRequest, accepted: Boolean) {
        if (currentTpa == request) currentTpa = null
    }
    override val clockMillis: Long get() = extras.clock.asLong
    override fun sendCommand(command: String) {
        commandSink.accept(command)
    }

    override fun isTeammate(entity: Entity): Boolean =
        entity is Player && entity !== self && (isTrustedName(entity.scoreboardName) || facts.isFriend(entity))

    override fun canModify(pos: BlockPos): Boolean {
        val center = ownSpawn
        if (center != null && spawnRadius > 0.0 && pos.closerToCenterThan(center, spawnRadius)) return false
        return extras.canModify?.test(pos) != false
    }

    override fun drainServerLines(): List<String> {
        if (pendingLines.isEmpty()) return emptyList()
        val drained = pendingLines.toList()
        pendingLines.clear()
        return drained
    }

    override val scoreboardLines: List<String>
        get() = currentScoreboard

    override val economy: Economy?
        get() {
            val base = extras.baseEconomy
            val hasMarketCommands = with(profile.commands.market) {
                sell != null || shop != null || orders != null || auction != null || auctionSell != null
            }
            if (base == null && !hasEconomySignal && !hasMarketCommands) return null
            return LiveEconomyView(base)
        }

    /**
     * Ingests a raw chat line via [StatusParser], updates tracked combat tag, hearts, balances, multipliers and
     * pending TPA requests, queues the line for [Smp], and returns the parsed [ServerEvent]s.
     */
    public fun onChat(text: String): List<ServerEvent> = ingestText(text)

    /**
     * Ingests a raw actionbar line via [StatusParser], updates tracked status fields, queues the line for [Smp],
     * and returns the parsed [ServerEvent]s.
     */
    public fun onActionBar(text: String): List<ServerEvent> = ingestText(text)

    /**
     * Ingests the latest scoreboard sidebar [lines] via [StatusParser], updates tracked status fields, stores
     * [scoreboardLines] for [Smp], and returns the parsed [ServerEvent]s.
     */
    public fun onScoreboard(lines: Collection<String>): List<ServerEvent> {
        val snapshot = lines.toList()
        currentScoreboard = snapshot
        val events = StatusParser.parseAll(snapshot, profile.statusRules)
        events.forEach(::applyParsedEvent)
        return events
    }

    /**
     * Records a player death at [pos], creating an active [Grave] for autonomous recovery.
     */
    @JvmOverloads
    public fun onDeath(pos: BlockPos, causedByLava: Boolean = false) {
        currentGrave = Grave(pos.immutable(), clockMillis, causedByLava)
    }

    /**
     * Scans an open [ContainerMenu] using [MenuScanner] for auction/shop listings, buy orders and sell quotes and
     * merges them into [economy]; returns how many market entries were extracted.
     */
    @JvmOverloads
    public fun onContainerScreen(
        menu: ContainerMenu,
        source: ListingSource = ListingSource.AUCTION,
        category: String = "default",
    ): Int {
        val listings = MenuScanner.readListings(menu, source)
        val orders = MenuScanner.readBuyOrders(menu)
        val quotes = MenuScanner.readShopQuotes(menu, category)
        if (listings.isNotEmpty()) {
            scannedListings.removeAll { it.source == source }
            scannedListings += listings
            hasEconomySignal = true
        }
        if (orders.isNotEmpty()) {
            scannedOrders.clear()
            scannedOrders += orders
            hasEconomySignal = true
        }
        if (quotes.isNotEmpty()) {
            scannedQuotes.removeAll { it.category == category }
            scannedQuotes += quotes
            hasEconomySignal = true
        }
        return listings.size + orders.size + quotes.size
    }

    /**
     * Builds a ready-to-run [Smp] game mode wired directly to this [LevelSenses] and its [profile].
     */
    @JvmOverloads
    public fun createGameMode(
        restock: RestockOptions = RestockOptions(),
        kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
        initialStash: StashState = StashState(),
    ): Smp = Smp(
        smpSenses = this,
        options = profile.options,
        initialStash = initialStash,
        statusRules = profile.statusRules,
        restock = restock,
        party = profile.party,
        kitRenewal = kitRenewal,
    )

    /**
     * Updates combat/teleport cooldown timers and refreshes [worldScan] from [level].
     */
    override fun scan() {
        advanceTimers()
        val me = self ?: return
        val entityBox = AABB.ofSize(
            me.position(),
            ENTITY_SCAN_RADIUS * 2,
            VERTICAL_SCAN_HALF * 2,
            ENTITY_SCAN_RADIUS * 2,
        )
        val players = level.players().filter {
            it !== me && it.isAlive && !it.isSpectator && it.distanceTo(me) <= ENTITY_SCAN_RADIUS
        }
        val entities = EntityScan(
            players = players,
            opponents = players.filter(::isOpponent),
            teammates = players.filter(::isTeammate),
            hostiles = level.getEntitiesOfClass(Enemy::class.java, entityBox) { it.isAlive },
            crystals = level.getEntitiesOfClass(EndCrystal::class.java, entityBox) { it.isAlive },
        )
        worldScan = WorldScan(entities, LevelScanner.scanBlocks(level, me.blockPosition(), blocks))
    }

    private fun ingestText(text: String): List<ServerEvent> {
        pendingLines.addLast(text)
        while (pendingLines.size > MAX_PENDING_LINES) pendingLines.removeFirst()
        val events = StatusParser.parseLine(text, profile.statusRules)
        events.forEach(::applyParsedEvent)
        return events
    }

    private fun applyParsedEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.BalanceUpdated -> {
                parsedBalance = event.balance
                hasEconomySignal = true
            }
            is ServerEvent.SecondaryCurrencyUpdated -> {
                parsedSecondaryBalance = event.balance
                hasEconomySignal = true
            }
            is ServerEvent.MultiplierUpdated -> {
                val key = event.category.lowercase(Locale.ROOT)
                when {
                    key == "all" -> globalMultiplier = event.multiplier
                    key in STACK_CATEGORIES -> stackedMultipliers[key] = event.multiplier
                    else -> multipliers[key] = event.multiplier
                }
                hasEconomySignal = true
            }
            is ServerEvent.CombatTagUpdated -> parsedCombatTagTicks = event.remainingTicks.coerceAtLeast(0)
            is ServerEvent.HeartsUpdated -> parsedHearts = event.hearts
            is ServerEvent.TpaOffer -> currentTpa = TeleportRequest(
                sender = event.sender,
                isHere = event.isHere,
                isTeammate = isTrustedName(event.sender),
            )
            else -> Unit
        }
    }

    private fun advanceTimers() {
        val now = clockMillis
        val elapsedTicks = if (lastScanClockMillis < 0L) {
            0
        } else {
            val delta = ((now - lastScanClockMillis) / 50L).toInt()
            if (delta > 0) delta else SCAN_TICKS
        }
        lastScanClockMillis = now
        if (elapsedTicks > 0) {
            parsedCombatTagTicks = (parsedCombatTagTicks - elapsedTicks).coerceAtLeast(0)
            parsedTeleportCooldownTicks = (parsedTeleportCooldownTicks - elapsedTicks).coerceAtLeast(0)
        }
    }

    private fun isTrustedName(name: String): Boolean =
        profile.party.trustedTeammates.any { it.equals(name, ignoreCase = true) }

    private inner class LiveEconomyView(private val base: Economy?) : Economy {
        override val balance: Double
            get() = parsedBalance ?: base?.balance ?: 0.0
        override val secondaryBalance: Double
            get() = parsedSecondaryBalance ?: base?.secondaryBalance ?: 0.0
        override fun sellMultiplier(category: String): Double {
            val baseMult = multipliers[category.lowercase(Locale.ROOT)]
                ?: globalMultiplier
                ?: base?.sellMultiplier(category)
                ?: 1.0
            val boost = stackedMultipliers.values.fold(1.0) { acc, value -> acc * value }
            return baseMult * boost
        }
        override val sellQuotes: List<SellQuote>
            get() = if (scannedQuotes.isNotEmpty()) scannedQuotes.toList() else base?.sellQuotes.orEmpty()
        override val buyOrders: List<BuyOrder>
            get() = if (scannedOrders.isNotEmpty()) scannedOrders.toList() else base?.buyOrders.orEmpty()
        override val listings: List<Listing>
            get() = if (scannedListings.isNotEmpty()) scannedListings.toList() else base?.listings.orEmpty()
        override val conversions: List<Conversion>
            get() = base?.conversions.orEmpty()
    }

    private companion object {
        const val ENTITY_SCAN_RADIUS = 48.0
        const val VERTICAL_SCAN_HALF = 24.0
        const val SCAN_TICKS = 20
        const val MAX_PENDING_LINES = 256
        val STACK_CATEGORIES = setOf("booster", "event", "global_boost")

        fun defaultFacts(profile: Profile): RoundFacts = object : RoundFacts {
            override val state: RoundState = RoundState.PLAYING
            override val countdownSeconds: Int? = null
            override val matchSeconds: Int = 0
            override val ownName: String = profile.ownName
        }
    }
}
