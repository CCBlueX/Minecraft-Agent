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

import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.stations.Station
import java.io.File

/**
 * @agent claude-opus-5-6
 */
internal fun smpOf(
    senses: Senses,
    options: Options = Options(),
    stash: StashState = StashState(),
    rules: StatusRules = sampleRules,
    party: PartyOptions = PartyOptions(),
    ledger: PartyMarketLedger? = null,
    stations: List<Station> = emptyList(),
    file: SnapshotFile<SmpSnapshot>? = null,
): Smp {
    val config = SmpConfig(options, rules = rules, party = party, ledger = ledger, stash = stash)
    return Smp(senses, config.withStations(*stations.toTypedArray()), file).also { file?.flush() }
}

/**
 * @agent claude-opus-5-6
 */
internal fun snapshotFile(file: File): SnapshotFile<SmpSnapshot> = SnapshotFile(SmpSnapshot::class.java, file)

/**
 * @agent claude-opus-5-6
 */
internal fun Smp.done(task: String): Int = session?.done(task) ?: 0

/**
 * @agent claude-opus-5-6
 */
internal fun Smp.count(stat: Stat): Int = session?.count(stat) ?: 0
