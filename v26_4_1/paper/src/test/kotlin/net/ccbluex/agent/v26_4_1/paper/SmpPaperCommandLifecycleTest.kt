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

package net.ccbluex.agent.v26_4_1.paper

import net.ccbluex.agent.bukkit.AgentCommand
import net.ccbluex.agent.bukkit.Bot
import net.ccbluex.agent.bukkit.Skins
import net.ccbluex.agent.bukkit.SmpHost
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ShulkerEntry
import net.ccbluex.agent.skills.games.smp.ShulkerKind
import net.ccbluex.agent.skills.games.smp.ShulkerLocation
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.stations.Enchanting
import net.ccbluex.agent.skills.stations.Grindstone
import net.ccbluex.agent.skills.stations.NetheriteCrafting
import net.ccbluex.agent.skills.stations.Smithing
import net.ccbluex.agent.skills.stations.Stasis
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The life of an SMP bot run through `/agent smp` on Paper.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpPaperCommandLifecycleTest {
    private val server = StubServer()
    private val messages = ArrayList<String>()
    private val sender = stubSender(messages)
    private val command = object : Command("agent") {
        override fun execute(sender: CommandSender, commandLabel: String, args: Array<String>): Boolean = true
    }
    private val kitShulker = ShulkerEntry("pvp-kit-1", ShulkerKind.PVP_KIT, ShulkerLocation.ENDER_CHEST, itemCount = 14)

    @Test
    fun `agent smp attaches, reports and stops a bot that keeps its session over a respawn`(@TempDir dir: File) {
        val stations = arrayOf(
            Smithing(keepLastTemplate = true),
            Enchanting(),
            Grindstone(),
            NetheriteCrafting(),
            Stasis(emptyList()),
        )
        val host = SmpHost(dir, SmpConfig().withStations(*stations)).bind(server.bots)
        val agentCommand = AgentCommand(server.bots, Skins(server.plugin), host)
        val bot = server.spawn("CmdTrader")
        assertNotNull(bot.body)

        verifyCompletionsAndUnknownRole(agentCommand, host)

        agentCommand.run("smp", "CmdTrader", "trader")
        assertTrue(messages.last().contains("plays SMP (trader)"), "expected attach reply: ${messages.last()}")
        val smp = assertNotNull(host.get("CmdTrader"))
        assertSame(smp, bot.game)
        assertEquals(Role.TRADER, smp.config.party.role)
        assertTrue(smp.config.tasks.map { it.name }.containsAll(stations.map { it.name }), "has every station")

        verifyRespawnKeepsShulkers(host, bot)
        verifyStatus(agentCommand, host)

        assertTrue("CmdTrader" in agentCommand.complete("smp", "stop", ""))
        agentCommand.run("smp", "stop", "CmdTrader")
        assertTrue(messages.last().contains("Stopped SMP for CmdTrader"))
        assertNull(host.get("CmdTrader"))
        assertNull(bot.game)
        agentCommand.run("smp", "CmdTrader", "WATCHER")
        assertEquals(Role.WATCHER, assertNotNull(host.get("CmdTrader")).config.party.role)
        host.close()
    }

    private fun AgentCommand.run(vararg args: String) {
        onCommand(sender, command, "agent", arrayOf(*args))
    }

    private fun AgentCommand.complete(vararg args: String): List<String> =
        onTabComplete(sender, command, "agent", arrayOf(*args))

    private fun verifyCompletionsAndUnknownRole(agentCommand: AgentCommand, host: SmpHost) {
        assertTrue("smp" in agentCommand.complete("s"), "tab completion lists smp")
        val targets = agentCommand.complete("smp", "")
        assertTrue(targets.containsAll(listOf("status", "stop", "CmdTrader")), "lists status, stop and bot name")
        val roles = agentCommand.complete("smp", "CmdTrader", "")
        assertTrue(roles.containsAll(listOf("general", "farmer", "trader", "watcher")), "lists all SMP roles")

        agentCommand.run("smp", "CmdTrader", "bogus")
        assertTrue(messages.last().contains("Unknown SMP role"), "rejected bogus role: ${messages.last()}")
        assertNull(host.get("CmdTrader"))
    }

    private fun verifyRespawnKeepsShulkers(host: SmpHost, bot: Bot) {
        val before = server.begin(bot)
        before.restore(assertNotNull(before.snapshot()).copy(shulkers = listOf(kitShulker), ticks = 120L))
        host.died(bot)
        host.despawned(bot)
        server.flush()
        val saved = SnapshotFile(SmpSnapshot::class.java, host.fileFor("CmdTrader")).load().join()
        assertEquals(listOf(kitShulker), assertNotNull(saved).shulkers)

        server.bots.respawn(bot)
        assertEquals(listOf(kitShulker), server.begin(bot).snapshot()?.shulkers)
        assertSame(host.get("CmdTrader"), bot.game, "the respawned bot plays the host's session")
    }

    private fun verifyStatus(agentCommand: AgentCommand, host: SmpHost) {
        assertTrue("CmdTrader" in agentCommand.complete("smp", "status", ""), "completes the bots that play SMP")
        agentCommand.run("smp", "status")
        assertTrue(messages.last().contains("CmdTrader [trader]"), "status lists all bots: ${messages.last()}")
        agentCommand.run("smp", "status", "CmdTrader")
        assertTrue("shulkers=1k/0c" in messages.last(), "detailed line: ${messages.last()}")
        val status = assertNotNull(host.statusOf("CmdTrader"))
        assertEquals(Role.TRADER, status.role)
        assertEquals(1, status.kitShulkers)
        assertEquals(1, host.statusAll().size)
    }
}
