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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.bukkit

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.market.PartyMarketLedger
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

/**
 * The MinecraftAgent plugin: [Bots] for other plugins and the `/agent` command, the same on every server platform.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
internal class AgentPlugin : JavaPlugin() {

    private var smpHost: SmpHost? = null

    override fun onEnable() {
        MinecraftAgent.start(this)
        val host = SmpHost(File(dataFolder, "smp"), SmpConfig().withLedger(PartyMarketLedger()))
            .bind(MinecraftAgent.bots())
        smpHost = host
        val command = AgentCommand(MinecraftAgent.bots(), Skins(this), host)
        getCommand("agent")?.let {
            it.executor = command
            it.tabCompleter = command
        }
    }

    override fun onDisable() {
        smpHost?.close()
        smpHost = null
        MinecraftAgent.stop()
    }
}
