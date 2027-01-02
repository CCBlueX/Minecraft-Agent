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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.stations.Stasis
import net.ccbluex.agent.skills.stations.Station

/**
 * Everything a host tells a bot about its server. The bot does the first of [tasks] it can do, so their order is their
 * priority.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class SmpConfig @JvmOverloads constructor(
    public val options: Options = Options(),
    public val commands: Commands = Commands.NONE,
    public val rules: StatusRules = StatusRules(),
    public val party: PartyOptions = PartyOptions(),
    public val tasks: List<Task> = Tasks.DEFAULT,
    public val economy: Economy? = null,
    public val ledger: PartyMarketLedger? = null,
    public val stash: StashState = StashState(),
    public val spawn: Vec3? = null,
    public val spawnRadius: Double = 128.0,
) {
    public fun withOptions(options: Options): SmpConfig = copy(options = options)

    public fun withCommands(commands: Commands): SmpConfig = copy(commands = commands)

    public fun withRules(rules: StatusRules): SmpConfig = copy(rules = rules)

    public fun withParty(party: PartyOptions): SmpConfig = copy(party = party)

    public fun withRole(role: Role): SmpConfig = copy(party = party.copy(role = role))

    public fun withEconomy(economy: Economy?): SmpConfig = copy(economy = economy)

    public fun withLedger(ledger: PartyMarketLedger?): SmpConfig = copy(ledger = ledger)

    public fun withStash(stash: StashState): SmpConfig = copy(stash = stash)

    public fun withSpawn(center: Vec3, radius: Double): SmpConfig = copy(spawn = center, spawnRadius = radius)

    public fun withTasks(tasks: List<Task>): SmpConfig = copy(tasks = tasks)

    /**
     * Adds [task] before the task named [before], or as the last one. It replaces a task of the same name.
     */
    @JvmOverloads
    public fun withTask(task: Task, before: String? = null): SmpConfig {
        val others = tasks.filter { it.name != task.name }
        val index = if (before == null) others.size else others.indexOfFirst { it.name == before }
        require(index >= 0) { "No task named $before, only ${others.map { it.name }}" }
        return copy(tasks = others.take(index) + task + others.drop(index))
    }

    public fun withoutTasks(vararg names: String): SmpConfig = copy(tasks = tasks.filter { it.name !in names })

    /**
     * Adds a task for each of [stations], in their order, right after the bot has renewed its kit, or for [Stasis]
     * before all but leaving a raided base.
     *
     * @agent gemini-4-neon
     */
    public fun withStations(vararg stations: Station): SmpConfig {
        val (rescues, others) = stations.map { StationTask(it) }.partition { it.station is Stasis }
        return insert(rescues, after = Tasks.EVACUATE, atEnd = false)
            .insert(others, after = Tasks.RENEW_KIT, atEnd = true)
    }

    /** @agent gemini-4-neon */
    private fun insert(added: List<Task>, after: String, atEnd: Boolean): SmpConfig {
        val others = tasks.filter { task -> added.none { it.name == task.name } }
        val index = others.indexOfFirst { it.name == after }
            .let { if (it >= 0) it + 1 else if (atEnd) others.size else 0 }
        return copy(tasks = others.take(index) + added + others.drop(index))
    }
}
