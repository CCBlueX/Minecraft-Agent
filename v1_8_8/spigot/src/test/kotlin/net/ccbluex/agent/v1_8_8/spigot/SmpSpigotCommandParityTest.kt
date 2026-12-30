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
import net.ccbluex.agent.bukkit.SmpHostConfig
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.EnchantingLoop
import net.ccbluex.agent.skills.games.smp.EnchantingOptions
import net.ccbluex.agent.skills.games.smp.GrindstoneLoop
import net.ccbluex.agent.skills.games.smp.GrindstoneOptions
import net.ccbluex.agent.skills.games.smp.LevelSenses
import net.ccbluex.agent.skills.games.smp.NetheriteCraftOptions
import net.ccbluex.agent.skills.games.smp.NetheriteCrafting
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ShulkerEntry
import net.ccbluex.agent.skills.games.smp.ShulkerKind
import net.ccbluex.agent.skills.games.smp.ShulkerLocation
import net.ccbluex.agent.skills.games.smp.SmithingOptions
import net.ccbluex.agent.skills.games.smp.SmithingUpgrade
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.StasisOptions
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.WorldBorder
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.server.v1_8_R3.DispenserRegistry
import org.bukkit.Location
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.util.function.Consumer
import java.util.logging.Logger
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
 * Verifies Round 11 Spigot 1.8.8 parity: `SmithingUpgrade` cleanly disabled on [Mechanics.V1_8], `EnchantingLoop`
 * item classification, schema v4 [ShulkerEntry] persistence across respawn, and `/agent smp` command & tab-completion.
 *
 * @agent gemini-4-neon
 */
class SmpSpigotCommandParityTest {

    @Test
    fun `1_8_8 disables smithing cleanly, supports enchanting, v4 shulker catalog and agent smp command`(
        @TempDir dir: File,
    ) {
        val legacyLevel = LegacyStubLevel()
        assertFalse(SmithingUpgrade.isSupported(legacyLevel), "1.8.8 has no Smithing Table")
        assertFalse(GrindstoneLoop.isSupported(legacyLevel), "1.8.8 has no Grindstone")
        assertFalse(NetheriteCrafting.isSupported(legacyLevel), "1.8.8 has no Netherite")
        assertTrue(EnchantingLoop.isEnchantableGear(StackView.of(McItemStack(McItems.DIAMOND_SWORD, 1))))

        val v4Entry = ShulkerEntry("kit-1", ShulkerKind.PVP_KIT, ShulkerLocation.ENDER_CHEST, itemCount = 10)
        val v4 = SmpSnapshot(savedAtTicks = 500L, shulkerCatalog = listOf(v4Entry))
        val decoded = assertNotNull(SmpSnapshotCodec.decode(SmpSnapshotCodec.encode(v4)))
        assertEquals(4, decoded.version)
        assertEquals(listOf(v4Entry), decoded.shulkerCatalog)

        val plugin = stubPlugin()
        val bots = Bots(plugin, NoopPlatform)
        val host = SmpHost.create(bots, dir)
            .withSmithingUpgrade(SmithingOptions(enabled = true))
            .withEnchantingLoop(EnchantingOptions(enabled = true))
            .withGrindstone(GrindstoneOptions(enabled = true))
            .withNetheriteCrafting(NetheriteCraftOptions(enabled = true))
            .withStasisRescue(StasisOptions(enabled = true))
        val cmd = AgentCommand(bots, Skins(plugin), host)
        val bukkitCmd = object : Command("agent") {
            override fun execute(sender: CommandSender, commandLabel: String, args: Array<String>): Boolean = true
        }
        val messages = ArrayList<String>()
        val sender = stubSender(messages)

        assertTrue("smp" in cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("s")))
        val sub = cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("smp", ""))
        assertTrue("status" in sub && "stop" in sub)
        val roles = cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("smp", "LegacyCmdBot", ""))
        assertTrue(listOf("general", "farmer", "trader", "watcher").all { it in roles })
        cmd.onCommand(sender, bukkitCmd, "agent", arrayOf("smp", "MissingBot", "farmer"))
        assertTrue(messages.last().contains("No bot named MissingBot"))

        val role = assertNotNull(SmpHostConfig.parseRole("farmer"))
        val attached = host.attachSession(
            name = "LegacyCmdBot",
            level = legacyLevel,
            profile = LevelSenses.Profile("LegacyCmdBot", party = PartyOptions(role = role)),
            commandSink = Consumer {},
            config = host.defaultConfig.withParty(PartyOptions(role = role)),
        )
        assertEquals(Role.FARMER, attached.smp.snapshot().party.role)
        attached.smp.restore(attached.smp.snapshot().copy(shulkerCatalog = listOf(v4Entry), savedAtTicks = 600L))
        assertTrue(host.onBodyDespawned("LegacyCmdBot"))
        val restored = assertNotNull(host.onBodyRespawned("LegacyCmdBot", legacyLevel))
        assertEquals(listOf(v4Entry), restored.smp.shulkerCatalog())
        assertTrue("LegacyCmdBot" in cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("smp", "status", "")))
        cmd.onCommand(sender, bukkitCmd, "agent", arrayOf("smp", "status", "LegacyCmdBot"))
        assertTrue(messages.last().contains("LegacyCmdBot [farmer]"))
        assertEquals(1, host.statusAll().size)
        assertTrue(host.detach("LegacyCmdBot"))
        assertNull(host.get("LegacyCmdBot"))
        host.close()
    }

    private fun stubPlugin(): Plugin = Proxy.newProxyInstance(
        Plugin::class.java.classLoader,
        arrayOf(Plugin::class.java),
    ) { _, m, _ ->
        when (m.name) {
            "getLogger" -> Logger.getLogger("SmpSpigotCommandParityTest")
            "getName" -> "SpigotAgentTest"
            "isEnabled" -> true
            else -> zeroReturn(m.returnType)
        }
    } as Plugin

    private fun stubSender(sink: MutableList<String>): CommandSender = Proxy.newProxyInstance(
        CommandSender::class.java.classLoader,
        arrayOf(CommandSender::class.java),
    ) { _, m, args ->
        if (m.name == "sendMessage" && args != null && args.isNotEmpty() && args[0] is String) {
            sink += args[0] as String
        }
        zeroReturn(m.returnType)
    } as CommandSender

    private object NoopPlatform : Platform {
        override fun start(plugin: Plugin, bots: Bots) = Unit
        override fun spawn(plugin: Plugin, location: Location, name: String, skin: BotSkin?): BotBody = error("unused")
        override fun toAgent(entity: BukkitEntity): Entity = error("unused")
        override fun hold(bot: Bot, location: Location) = Unit
        override fun release(bot: Bot) = Unit
        override fun equip(entity: BukkitPlayer, slot: EquipmentSlot, item: ItemStack) = Unit
    }

    private class LegacyStubLevel : Level {
        override val mechanics: Mechanics = Mechanics.V1_8
        override val minY: Int = 0
        override val height: Int = 256
        override fun getBlockState(pos: BlockPos): BlockState = error("unused")
        override fun getBlockEntity(pos: BlockPos): BlockEntityType? = null
        override fun getFluidState(pos: BlockPos) = error("unused")
        override fun players(): List<Player> = emptyList()
        override fun getEntity(id: Int): Entity? = null
        override fun getEntities(except: Entity?, area: AABB, predicate: (Entity) -> Boolean): List<Entity> =
            emptyList()
        override fun <T : Entity> getEntitiesOfClass(
            type: Class<T>,
            area: AABB,
            predicate: (T) -> Boolean,
        ): List<T> = emptyList()
        override val worldBorder: WorldBorder = object : WorldBorder {
            override val minX: Double = -1000.0
            override val minZ: Double = -1000.0
            override val maxX: Double = 1000.0
            override val maxZ: Double = 1000.0
            override val isShrinking: Boolean = false
        }
        override fun dimension(): String = Level.OVERWORLD
        override fun hasCeiling(): Boolean = false
        override fun hasChunk(chunkX: Int, chunkZ: Int): Boolean = false
        override fun getHeight(heightmap: Heightmap, x: Int, z: Int): Int = 64
        override val isDarkOutside: Boolean = false
        override val isBrightOutside: Boolean = true
        override val dayTime: Long = 1000L
        override fun getBlockCollisions(entity: Entity?, box: AABB): Iterable<VoxelShape> = emptyList()
        override fun blockEntities(chunkX: Int, chunkZ: Int, type: BlockEntityType): List<BlockPos> = emptyList()
        override fun findBlocks(
            chunkX: Int,
            chunkZ: Int,
            minY: Int,
            maxY: Int,
            test: (BlockState) -> Boolean,
        ): List<BlockPos> = emptyList()
        override fun signs(chunkX: Int, chunkZ: Int): Map<BlockPos, List<String>> = emptyMap()
        override val respawnPos: BlockPos = BlockPos(0, 64, 0)
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks =
            error("unused")
    }

    private companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            DispenserRegistry.c()
            defineGameTypes()
        }

        fun zeroReturn(type: Class<*>): Any? = when (type) {
            Boolean::class.javaPrimitiveType -> false
            Int::class.javaPrimitiveType -> 0
            Long::class.javaPrimitiveType -> 0L
            Float::class.javaPrimitiveType -> 0f
            Double::class.javaPrimitiveType -> 0.0
            else -> null
        }
    }
}
