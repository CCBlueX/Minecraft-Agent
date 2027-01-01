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
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.world.Level
import java.io.File
import java.util.Locale
import java.util.function.Consumer

/**
 * Runs the SMP bots of a server and keeps what they know in [storageDir], through deaths and restarts.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class SmpHost @JvmOverloads constructor(
    public val storageDir: File,
    public val config: SmpConfig = SmpConfig(),
) : BotListener {
    private class Entry(
        val name: String,
        val config: SmpConfig,
        val commandSink: Consumer<String>,
        val file: SnapshotFile<SmpSnapshot>,
        var senses: LevelSenses,
        var smp: Smp,
    )

    private val entries = LinkedHashMap<String, Entry>()
    private val ledgerFile = SnapshotFile(
        PartyMarketLedger.Snapshot::class.java,
        File(storageDir, "party-market-ledger.json"),
    )
    private var boundBots: Bots? = null

    init {
        config.ledger?.let { ledger -> ledgerFile.load().join()?.let(ledger::restore) }
    }

    public fun bind(bots: Bots): SmpHost = apply {
        boundBots?.removeListener(this)
        boundBots = bots
        bots.addListener(this)
    }

    /**
     * Lets [bot] play by [config]; without a [commandSink] it runs its commands as a player.
     */
    @JvmOverloads
    public fun attach(bot: Bot, config: SmpConfig = this.config, commandSink: Consumer<String>? = null): Smp {
        val level = checkNotNull(bot.body?.level) { "Bot ${bot.name} has no spawned body" }
        val sink = commandSink ?: Consumer { bot.player?.performCommand(it.trim().removePrefix("/")) }
        return attach(bot.name, level, config, sink).also(bot::play)
    }

    internal fun attach(name: String, level: Level, config: SmpConfig, commandSink: Consumer<String>): Smp {
        val file = SnapshotFile(SmpSnapshot::class.java, fileFor(name))
        val senses = LevelSenses(level, name, config, commandSink)
        val smp = Smp(senses, config, file)
        entries[key(name)] = Entry(name, config, commandSink, file, senses, smp)
        return smp
    }

    public fun get(name: String): Smp? = entries[key(name)]?.smp

    public fun statusOf(name: String): SmpBotStatus? = entries[key(name)]?.let { SmpBotStatus.of(it.name, it.smp) }

    public fun statusAll(): List<SmpBotStatus> = entries.values.map { SmpBotStatus.of(it.name, it.smp) }

    /**
     * Saves every bot without waiting for the disk.
     */
    public fun saveAll() {
        entries.values.forEach { it.smp.save() }
        config.ledger?.let { ledgerFile.save(it.snapshot()) }
    }

    /**
     * Saves the bot and forgets it; false when it does not play here.
     */
    public fun detach(name: String): Boolean {
        val entry = entries.remove(key(name)) ?: return false
        entry.smp.save()
        config.ledger?.let { ledgerFile.save(it.snapshot()) }
        return true
    }

    /**
     * Saves everything and waits until it is written.
     */
    public fun close() {
        saveAll()
        boundBots?.removeListener(this)
        boundBots = null
        entries.clear()
        ledgerFile.flush()
    }

    override fun spawned(bot: Bot) {
        val level = bot.body?.level ?: return
        respawned(bot.name, level)?.let(bot::play)
    }

    internal fun respawned(name: String, level: Level): Smp? {
        val entry = entries[key(name)] ?: return null
        val senses = LevelSenses(level, entry.name, entry.config, entry.commandSink)
        senses.activeGrave = entry.senses.activeGrave
        val smp = Smp(senses, entry.config, entry.file)
        entry.smp.snapshot()?.let(smp::restore)
        entry.senses = senses
        entry.smp = smp
        return smp
    }

    override fun despawned(bot: Bot) {
        entries[key(bot.name)]?.smp?.save()
    }

    override fun died(bot: Bot) {
        val entry = entries[key(bot.name)] ?: return
        bot.body?.player?.let { entry.senses.onDeath(it.blockPosition()) }
        entry.smp.save()
    }

    override fun removed(bot: Bot) {
        detach(bot.name)
    }

    internal fun fileFor(name: String): File =
        File(storageDir, name.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "bot" } + "-smp.json")

    private fun key(name: String): String = name.trim().lowercase(Locale.ROOT)
}
