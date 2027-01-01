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

package net.ccbluex.agent.bukkit

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.games.smp.AnvilOptions
import net.ccbluex.agent.skills.games.smp.BrewOptions
import net.ccbluex.agent.skills.games.smp.EnchantingOptions
import net.ccbluex.agent.skills.games.smp.GrindstoneOptions
import net.ccbluex.agent.skills.games.smp.KitRenewalOptions
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.NetheriteCraftOptions
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ServerEvent
import net.ccbluex.agent.skills.games.smp.SmithingOptions
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpSnapshotStore
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions
import net.ccbluex.agent.skills.games.smp.StasisOptions
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.VillagerOptions
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.PartyMarketLedgerStore
import net.ccbluex.agent.world.Level
import java.io.File
import java.util.Locale
import java.util.function.Consumer

/**
 * Server-side SMP lifecycle manager bridging [Bots], [LevelSenses], [SmpSnapshotStore] and optional
 * [PartyMarketLedger] on Paper 26.4.1 and Spigot 1.8.8: automatically checkpoints each bot's SMP snapshot on despawn,
 * death, chunk unload and server shutdown, and restores it cleanly (with `.bak` corruption self-healing) when the bot
 * respawns or the server restarts.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class SmpHost @JvmOverloads constructor(
    public val storageDir: File,
    public val defaultCheckpoint: SnapshotCheckpointOptions = SnapshotCheckpointOptions(),
    public val ledger: PartyMarketLedger? = null,
) : BotListener {

    /**
     * Attached SMP session record owned by [SmpHost] for one bot.
     *
     * @agent gemini-4-neon
     */
    public class ManagedBot internal constructor(
        public val name: String,
        public val profile: LevelSenses.Profile,
        public val store: SmpSnapshotStore,
        public val config: SmpHostConfig,
        internal val commandSink: Consumer<String>,
        senses: LevelSenses,
        smp: Smp,
    ) {
        /**
         * Live [LevelSenses] bound to the bot's current level.
         */
        public var senses: LevelSenses = senses
            internal set

        /**
         * Active [Smp] game mode bound to [store] and optional shared ledger.
         */
        public var smp: Smp = smp
            internal set

        /**
         * Number of times this bot's SMP session has been restored across spawns or restarts.
         */
        public var restoreCount: Int = 0
            internal set
    }

    /**
     * Crash-resilient disk store persisting [ledger] across restarts with `.bak` fallback, or null when no [ledger]
     * is attached.
     */
    public val ledgerStore: PartyMarketLedgerStore? = ledger?.let {
        PartyMarketLedgerStore(File(storageDir, "party-market-ledger.json"))
    }

    init {
        if (ledger != null) {
            storageDir.mkdirs()
            ledgerStore?.restoreInto(ledger)
        }
    }

    private val managed = LinkedHashMap<String, ManagedBot>()
    private var boundBots: Bots? = null

    /**
     * Host-wide default [SmpHostConfig] applied to bots attached via the legacy parameter overloads.
     */
    public var defaultConfig: SmpHostConfig = SmpHostConfig.DEFAULT
        private set

    /**
     * Sets default [FairValueOptions] for subsequently attached bots on this host.
     */
    public fun withFairValue(options: FairValueOptions): SmpHost = configure(defaultConfig.withFairValue(options))

    /**
     * Sets default [BrewOptions] for subsequently attached bots on this host.
     */
    public fun withBrewing(options: BrewOptions): SmpHost = configure(defaultConfig.withBrewing(options))

    /**
     * Sets default [VillagerOptions] for subsequently attached bots on this host.
     */
    public fun withVillagerHall(options: VillagerOptions): SmpHost = configure(defaultConfig.withVillagerHall(options))

    /**
     * Sets default [AnvilOptions] for subsequently attached bots on this host.
     */
    public fun withAnvilUpgrade(options: AnvilOptions): SmpHost = configure(defaultConfig.withAnvilUpgrade(options))

    /**
     * Sets default [SmithingOptions] for subsequently attached bots on this host.
     */
    public fun withSmithingUpgrade(options: SmithingOptions): SmpHost =
        configure(defaultConfig.withSmithingUpgrade(options))

    /**
     * Sets default [EnchantingOptions] for subsequently attached bots on this host.
     */
    public fun withEnchantingLoop(options: EnchantingOptions): SmpHost =
        configure(defaultConfig.withEnchantingLoop(options))

    /**
     * Sets default [GrindstoneOptions] for subsequently attached bots on this host.
     */
    public fun withGrindstone(options: GrindstoneOptions): SmpHost = configure(defaultConfig.withGrindstone(options))

    /**
     * Sets default [NetheriteCraftOptions] for subsequently attached bots on this host.
     */
    public fun withNetheriteCrafting(options: NetheriteCraftOptions): SmpHost =
        configure(defaultConfig.withNetheriteCrafting(options))

    /**
     * Sets default [StasisOptions] for subsequently attached bots on this host.
     */
    public fun withStasisRescue(options: StasisOptions): SmpHost = configure(defaultConfig.withStasisRescue(options))

    /**
     * Sets default [PartyOptions] override for subsequently attached bots on this host.
     */
    public fun withParty(options: PartyOptions): SmpHost = configure(defaultConfig.withParty(options))

    private fun configure(updated: SmpHostConfig): SmpHost = apply { defaultConfig = updated }

    /**
     * Attaches a live [bot] under [role] using [config] (defaulting to [defaultConfig] with [role] party wiring).
     */
    @JvmOverloads
    public fun attachRole(
        bot: Bot,
        role: Role,
        config: SmpHostConfig = defaultConfig,
        commandSink: Consumer<String>? = null,
    ): ManagedBot {
        val party = (config.party ?: PartyOptions()).copy(role = role)
        return attach(bot, LevelSenses.Profile(bot.name, party = party), config.withParty(party), commandSink)
    }

    /**
     * Saves, detaches and stops SMP execution for [bot]; returns true when [bot] was managed by this host.
     */
    public fun stopBot(bot: Bot): Boolean {
        val detached = detach(bot.name)
        bot.stop()
        return detached
    }

    /**
     * Binds this host to [bots] as a [BotListener] so every spawn, despawn, death and removal is tracked automatically.
     */
    public fun bind(bots: Bots): SmpHost = apply {
        boundBots?.removeListener(this)
        boundBots = bots
        bots.addListener(this)
    }

    /**
     * Attaches an SMP lifecycle session to a live Bukkit [bot] using a full-stack [SmpHostConfig].
     */
    @JvmOverloads
    public fun attach(
        bot: Bot,
        profile: LevelSenses.Profile,
        config: SmpHostConfig,
        commandSink: Consumer<String>? = null,
    ): ManagedBot {
        val sink = commandSink ?: Consumer { raw ->
            val clean = raw.trim().removePrefix("/")
            if (clean.isNotEmpty()) bot.player?.performCommand(clean)
        }
        val level = checkNotNull(bot.body?.level) { "Bot ${bot.name} has no spawned body" }
        val entry = attachSession(bot.name, level, profile, sink, config)
        bot.play(entry.smp)
        return entry
    }

    /**
     * Attaches an SMP lifecycle session to a live Bukkit [bot], restoring any persisted snapshot (falling back to
     * `.bak` if corrupt) and starting [Bot.play] when [bot] currently has a spawned body.
     */
    @JvmOverloads
    public fun attach(
        bot: Bot,
        profile: LevelSenses.Profile,
        restock: RestockOptions = RestockOptions(),
        kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
        initialStash: StashState = StashState(),
        baseEconomy: Economy? = null,
        commandSink: Consumer<String>? = null,
    ): ManagedBot = attach(
        bot = bot,
        profile = profile,
        config = defaultConfig.copy(
            restock = restock,
            kitRenewal = kitRenewal,
            initialStash = initialStash,
            baseEconomy = baseEconomy,
        ),
        commandSink = commandSink,
    )

    /**
     * Attaches an SMP lifecycle session directly over [level] using a full-stack [SmpHostConfig], restoring any
     * existing `.json` or `.bak` snapshot from [storageDir].
     */
    public fun attachSession(
        name: String,
        level: Level,
        profile: LevelSenses.Profile,
        commandSink: Consumer<String>,
        config: SmpHostConfig,
    ): ManagedBot {
        storageDir.mkdirs()
        val effectiveProfile = config.party?.let { profile.copy(party = it) } ?: profile
        val store = SmpSnapshotStore(snapshotFileFor(name))
        val senses = LevelSenses(level, effectiveProfile, commandSink, baseEconomy = config.baseEconomy)
        val hasSaved = store.file.isFile || store.backupFile.isFile
        val smp = buildSmp(senses, store, config)
        val entry = ManagedBot(name, effectiveProfile, store, config, commandSink, senses, smp)
        if (hasSaved && store.load() != null) entry.restoreCount++
        ledger?.registerMember(effectiveProfile.ownName)
        managed[key(name)] = entry
        return entry
    }

    /**
     * Attaches an SMP lifecycle session directly over [level] (for headless host drivers and Paper/Spigot tests
     * without a full running server), restoring any existing `.json` or `.bak` snapshot from [storageDir].
     */
    @JvmOverloads
    public fun attachSession(
        name: String,
        level: Level,
        profile: LevelSenses.Profile,
        commandSink: Consumer<String>,
        restock: RestockOptions = RestockOptions(),
        kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
        initialStash: StashState = StashState(),
        baseEconomy: Economy? = null,
    ): ManagedBot = attachSession(
        name = name,
        level = level,
        profile = profile,
        commandSink = commandSink,
        config = defaultConfig.copy(
            restock = restock,
            kitRenewal = kitRenewal,
            initialStash = initialStash,
            baseEconomy = baseEconomy,
        ),
    )

    /**
     * Managed SMP entry for [name] (case-insensitive), or null when not attached.
     */
    public fun get(name: String): ManagedBot? = managed[key(name)]

    /**
     * All currently managed SMP entries.
     */
    public val all: List<ManagedBot>
        get() = managed.values.toList()

    /**
     * Live ops telemetry snapshot for managed bot [name], or null when [name] is not running SMP.
     */
    public fun statusOf(name: String): SmpBotStatus? = managed[key(name)]?.let(SmpBotStatus::from)

    /**
     * Live ops telemetry snapshots for every SMP bot managed by this host.
     */
    public fun statusAll(): List<SmpBotStatus> = managed.values.map(SmpBotStatus::from)

    /**
     * Persists a checkpoint for [name] when its body despawns or its chunk unloads; returns true when saved.
     */
    public fun onBodyDespawned(name: String): Boolean {
        val entry = managed[key(name)] ?: return false
        val saved = entry.store.saveFrom(entry.smp)
        if (ledger != null) ledgerStore?.saveFrom(ledger)
        return saved
    }

    /**
     * Rebinds [name] onto a freshly spawned [level], restores its persisted snapshot (recovering from `.bak` on
     * primary corruption), and returns the refreshed [ManagedBot]; null when [name] is not attached.
     */
    public fun onBodyRespawned(name: String, level: Level): ManagedBot? {
        val entry = managed[key(name)] ?: return null
        val freshSenses = LevelSenses(level, entry.profile, entry.commandSink, baseEconomy = entry.config.baseEconomy)
        val freshSmp = buildSmp(freshSenses, entry.store, entry.config)
        entry.senses = freshSenses
        entry.smp = freshSmp
        entry.restoreCount++
        return entry
    }

    /**
     * Passes a line the server wrote to the bot [name].
     *
     * @agent claude-opus-5-6
     */
    public fun onServerMessage(name: String, text: String): List<ServerEvent> =
        managed[key(name)]?.smp?.onServerMessage(text).orEmpty()

    /**
     * Passes what the player [sender] wrote to the bot [name].
     *
     * @agent claude-opus-5-6
     */
    public fun onPlayerChat(name: String, sender: String, text: String): List<ServerEvent> =
        managed[key(name)]?.smp?.onPlayerChat(sender, text).orEmpty()

    /**
     * Passes the text above the hotbar to the bot [name].
     *
     * @agent claude-opus-5-6
     */
    public fun onActionBar(name: String, text: String): List<ServerEvent> =
        managed[key(name)]?.smp?.onActionBar(text).orEmpty()

    /**
     * Passes the lines of the sidebar to the bot [name].
     *
     * @agent claude-opus-5-6
     */
    public fun onScoreboard(name: String, lines: List<String>): List<ServerEvent> =
        managed[key(name)]?.smp?.onScoreboard(lines).orEmpty()

    /**
     * Saves atomic checkpoints for every attached bot (for graceful server shutdown or reload); returns how many
     * snapshots succeeded.
     */
    public fun saveAll(): Int {
        val count = managed.values.count { it.store.saveFrom(it.smp) }
        if (ledger != null) ledgerStore?.saveFrom(ledger)
        return count
    }

    /**
     * Saves and detaches [name] from this host.
     */
    public fun detach(name: String): Boolean {
        val entry = managed.remove(key(name)) ?: return false
        entry.store.saveFrom(entry.smp)
        if (ledger != null) ledgerStore?.saveFrom(ledger)
        return true
    }

    /**
     * Saves every managed bot and unregisters from any bound [Bots] manager.
     */
    public fun close() {
        saveAll()
        boundBots?.removeListener(this)
        boundBots = null
        managed.clear()
    }

    override fun spawned(bot: Bot) {
        val level = bot.body?.level ?: return
        val entry = onBodyRespawned(bot.name, level) ?: return
        bot.play(entry.smp)
    }

    override fun despawned(bot: Bot) {
        onBodyDespawned(bot.name)
    }

    override fun died(bot: Bot) {
        val entry = managed[key(bot.name)] ?: return
        val pos = bot.body?.player?.blockPosition()
        if (pos != null) entry.senses.onDeath(pos)
        entry.store.saveFrom(entry.smp)
    }

    override fun removed(bot: Bot) {
        detach(bot.name)
    }

    /**
     * Snapshot file path for [name] under [storageDir].
     */
    public fun snapshotFileFor(name: String): File {
        val safe = name.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "bot" }
        return File(storageDir, "$safe-smp.json")
    }

    private fun buildSmp(senses: LevelSenses, store: SmpSnapshotStore, config: SmpHostConfig): Smp {
        val smp = senses.createGameMode(
            restock = config.restock,
            kitRenewal = config.kitRenewal,
            initialStash = config.initialStash,
        ).withFairValue(config.fairValue)
            .withBrewing(config.brewing)
            .withVillagerHall(config.villagerHall)
            .withAnvilUpgrade(config.anvilUpgrade)
            .withSmithingUpgrade(config.smithingUpgrade)
            .withEnchantingLoop(config.enchantingLoop)
            .withGrindstone(config.grindstone)
            .withNetheriteCrafting(config.netheriteCrafting)
            .withStasisRescue(config.stasisRescue)
            .withSnapshotStore(store, defaultCheckpoint)
        ledger?.let { smp.withMarketLedger(it) }
        return smp
    }

    private fun key(name: String): String = name.trim().lowercase(Locale.ROOT)

    public companion object {
        /**
         * Creates an [SmpHost] already bound to [bots] with checkpoints stored under [storageDir].
         */
        @JvmStatic
        @JvmOverloads
        public fun create(
            bots: Bots,
            storageDir: File,
            defaultCheckpoint: SnapshotCheckpointOptions = SnapshotCheckpointOptions(),
            ledger: PartyMarketLedger? = null,
        ): SmpHost = SmpHost(storageDir, defaultCheckpoint, ledger).bind(bots)
    }
}
