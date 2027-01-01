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
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.world.entity.Entity
import java.util.concurrent.CompletableFuture

/**
 * Plays on a survival multiplayer server with an economy, as [config] describes it. What the bot knows survives a
 * restart in [file]; it starts to play once that is read.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Smp @JvmOverloads constructor(
    override val senses: Senses,
    public val config: SmpConfig = SmpConfig(),
    private val file: SnapshotFile<SmpSnapshot>? = null,
) : GameMode {
    private var loading: CompletableFuture<SmpSnapshot?>? = file?.load()
    private var restored: SmpSnapshot? = null
    private var board: List<String> = emptyList()
    private val earlyEvents = ArrayList<ServerEvent>()

    /**
     * The game as its tasks see it, null until the bot plays.
     */
    public var session: Session? = null
        private set

    override val name: String get() = "SMP"
    override val phase: String get() = session?.phase ?: "Waiting"
    override val goal: String? get() = session?.goal

    /**
     * What the bot knows, null before it played or read its [file].
     */
    public fun snapshot(): SmpSnapshot? = session?.snapshot() ?: restored

    /**
     * Continues from [snapshot] instead of the saved one.
     */
    public fun restore(snapshot: SmpSnapshot) {
        loading = null
        restored = snapshot
        session?.restore(snapshot)
    }

    /**
     * Saves without waiting for the disk.
     */
    public fun save() {
        session?.snapshot()?.let { file?.save(it) }
    }

    /**
     * Takes a line of the chat as it is shown, and returns what the bot understood.
     */
    public fun onServerMessage(text: String): List<ServerEvent> {
        val chat = config.rules.chatIn(text) ?: return accept(config.rules.parse(text))
        return onPlayerChat(chat.sender, chat.text)
    }

    /**
     * Takes what the player [sender] wrote. Only trusted teammates are heard, and only for alarms.
     */
    public fun onPlayerChat(sender: String, text: String): List<ServerEvent> {
        if (!config.party.isTrusted(sender)) return emptyList()
        return accept(config.rules.parseChat(StatusRules.PlayerChat(sender, text)))
    }

    public fun onActionBar(text: String): List<ServerEvent> = accept(config.rules.parseBoard(listOf(text)))

    public fun onScoreboard(lines: Collection<String>): List<ServerEvent> {
        if (lines == board) return emptyList()
        board = lines.toList()
        return accept(config.rules.parseBoard(board))
    }

    public fun onServerEvent(event: ServerEvent) {
        session?.onEvent(event) ?: earlyEvents.add(event)
    }

    private fun accept(events: List<ServerEvent>): List<ServerEvent> = events.onEach(::onServerEvent)

    override fun tick(agent: Agent) {
        val loaded = loading
        if (loaded != null) {
            if (!loaded.isDone) return
            loading = null
            restored = loaded.join()
        }
        val current = session?.takeIf { it.agent === agent } ?: start(agent)
        current.tick()
    }

    private fun start(agent: Agent): Session {
        val started = Session(agent, senses, config) { file?.save(it) }
        restored?.let(started::restore)
        session = started
        earlyEvents.forEach(started::onEvent)
        earlyEvents.clear()
        return started
    }

    override fun damaged(agent: Agent, attacker: Entity?) {
        session?.damaged(attacker)
    }

    override fun stop(agent: Agent) {
        session?.let {
            it.stop()
            restored = it.snapshot()
        }
        session = null
    }
}
