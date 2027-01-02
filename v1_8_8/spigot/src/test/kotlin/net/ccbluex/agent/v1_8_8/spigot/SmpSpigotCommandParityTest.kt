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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.bukkit.AgentCommand
import net.ccbluex.agent.bukkit.Bot
import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.bukkit.BotSkin
import net.ccbluex.agent.bukkit.Bots
import net.ccbluex.agent.bukkit.Platform
import net.ccbluex.agent.bukkit.Skins
import net.ccbluex.agent.bukkit.SmpHost
import net.ccbluex.agent.math.BlockPos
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
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.server.v1_8_R3.DispenserRegistry
import org.bukkit.Location
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.util.function.Consumer
import java.util.logging.Logger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack
import net.minecraft.server.v1_8_R3.Items as McItems
import org.bukkit.entity.Entity as BukkitEntity
import org.bukkit.entity.Player as BukkitPlayer

/**
 * `/agent smp` and the stations on a 1.8.8 server.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpSpigotCommandParityTest {
    private val kitShulker = ShulkerEntry("kit-1", ShulkerKind.PVP_KIT, ShulkerLocation.ENDER_CHEST, itemCount = 10)
    private val messages = ArrayList<String>()
    private val sender: CommandSender = Proxy.newProxyInstance(
        CommandSender::class.java.classLoader,
        arrayOf(CommandSender::class.java),
    ) { _, method, args ->
        if (method.name == "sendMessage") args.orEmpty().filterIsInstance<String>().forEach(messages::add)
        defaultReturn(method.returnType)
    } as CommandSender
    private val plugin: Plugin = stub {
        when (it) {
            "getLogger" -> Logger.getLogger("SmpSpigotCommandParityTest")
            "getName" -> "SpigotAgentTest"
            "isEnabled" -> true
            else -> null
        }
    }
    private val command = object : Command("agent") {
        override fun execute(sender: CommandSender, commandLabel: String, args: Array<String>): Boolean = true
    }

    @BeforeTest
    fun bootstrap() {
        DispenserRegistry.c()
        defineGameTypes()
    }

    @Test
    fun `stations that 1_8_8 has no blocks for are never used`() {
        val agent = stubAgent("LegacyCrafter")
        for (station in listOf(Smithing(), Grindstone(), NetheriteCrafting())) {
            assertFalse(station.canUse(agent, BlockPos(10, 64, 10)), "${station.name} on 1.8.8")
        }
        assertTrue(Enchanting.isEnchantable(StackView.of(McItemStack(McItems.DIAMOND_SWORD, 1))))
    }

    @Test
    fun `agent smp completes, reports and stops a bot that keeps its session over a respawn`(@TempDir dir: File) {
        val config = SmpConfig()
            .withStations(Smithing(), Enchanting(), Grindstone(), NetheriteCrafting(), Stasis(emptyList()))
        val bots = Bots(plugin, NoPlatform)
        val host = SmpHost(dir, config)
        val agentCommand = AgentCommand(bots, Skins(plugin), host)

        assertTrue("smp" in agentCommand.complete("s"))
        assertTrue(agentCommand.complete("smp", "").containsAll(listOf("status", "stop")))
        val roles = agentCommand.complete("smp", "LegacyCmdBot", "")
        assertTrue(roles.containsAll(listOf("general", "farmer", "trader", "watcher")))
        agentCommand.run("smp", "MissingBot", "farmer")
        assertTrue(messages.last().contains("No bot named MissingBot"))

        val agent = stubAgent("LegacyCmdBot")
        val smp = host.attach("LegacyCmdBot", agent.body.level, config.withRole(Role.FARMER), Consumer {}).begin(agent)
        smp.restore(assertNotNull(smp.snapshot()).copy(shulkers = listOf(kitShulker), ticks = 600L))
        val respawned = assertNotNull(host.respawned("LegacyCmdBot", StubLevel()))
        assertEquals(listOf(kitShulker), respawned.begin(stubAgent("LegacyCmdBot")).snapshot()?.shulkers)

        assertTrue("LegacyCmdBot" in agentCommand.complete("smp", "status", ""))
        agentCommand.run("smp", "status", "LegacyCmdBot")
        assertTrue(messages.last().contains("LegacyCmdBot [farmer]"))
        assertEquals(1, host.statusAll().size)
        assertTrue(host.detach("LegacyCmdBot"))
        assertNull(host.get("LegacyCmdBot"))
        host.close()
        val saved = SnapshotFile(SmpSnapshot::class.java, host.fileFor("LegacyCmdBot")).load().join()
        assertEquals(listOf(kitShulker), assertNotNull(saved).shulkers)
    }

    private fun AgentCommand.run(vararg args: String) {
        onCommand(sender, command, "agent", arrayOf(*args))
    }

    private fun AgentCommand.complete(vararg args: String): List<String> =
        onTabComplete(sender, command, "agent", arrayOf(*args))

    private object NoPlatform : Platform {
        override fun start(plugin: Plugin, bots: Bots) = Unit
        override fun spawn(plugin: Plugin, location: Location, name: String, skin: BotSkin?): BotBody = error("unused")
        override fun toAgent(entity: BukkitEntity): Entity = error("unused")
        override fun hold(bot: Bot, location: Location) = Unit
        override fun release(bot: Bot) = Unit
        override fun equip(entity: BukkitPlayer, slot: EquipmentSlot, item: ItemStack) = Unit
    }
}
