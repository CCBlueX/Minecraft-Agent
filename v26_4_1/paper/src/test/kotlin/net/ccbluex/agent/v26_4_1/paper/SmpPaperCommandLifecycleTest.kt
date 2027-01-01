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
import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.bukkit.BotSkin
import net.ccbluex.agent.bukkit.Bots
import net.ccbluex.agent.bukkit.Platform
import net.ccbluex.agent.bukkit.Skins
import net.ccbluex.agent.bukkit.SmpHost
import net.ccbluex.agent.bukkit.SmpHostConfig
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.skills.games.smp.EnchantingOptions
import net.ccbluex.agent.skills.games.smp.GrindstoneOptions
import net.ccbluex.agent.skills.games.smp.NetheriteCraftOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ShulkerEntry
import net.ccbluex.agent.skills.games.smp.ShulkerKind
import net.ccbluex.agent.skills.games.smp.ShulkerLocation
import net.ccbluex.agent.skills.games.smp.SmithingOptions
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions
import net.ccbluex.agent.skills.games.smp.StasisOptions
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.WorldBorder
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.entity.Projectile
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bukkit.entity.Entity as BukkitEntity
import org.bukkit.entity.Player as BukkitPlayer

/**
 * Verifies `/agent smp <bot> <role>`, `/agent smp stop <bot>`, tab-completion, `BotListener` lifecycle hooks
 * (spawn/death/despawn/shutdown) and schema v4 [ShulkerEntry] persistence through [AgentCommand] and [SmpHost] on
 * Paper 26.4.1.
 *
 * @agent gemini-4-neon
 */
class SmpPaperCommandLifecycleTest {

    @Test
    fun `agent smp command attaches role, tab-completes, persists v4 catalog and stops cleanly`(@TempDir dir: File) {
        val plugin = stubPlugin()
        val world = stubWorld()
        val platform = StubPlatform(MinimalLevel(Level.OVERWORLD))
        val bots = Bots(plugin, platform)
        val host = SmpHost.create(bots, dir, SnapshotCheckpointOptions(intervalTicks = 100), PartyMarketLedger())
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

        val spawnedBot = bots.spawn(Location(world, 10.0, 64.0, 10.0), "CmdTrader")
        assertNotNull(spawnedBot.body)

        verifyTabCompletionAndInvalidRole(cmd, sender, bukkitCmd, messages, host)

        cmd.onCommand(sender, bukkitCmd, "agent", arrayOf("smp", "CmdTrader", "trader"))
        assertTrue(messages.last().contains("plays SMP (trader)"), "expected attach reply: ${messages.last()}")
        val entry = assertNotNull(host.get("CmdTrader"))
        assertEquals(Role.TRADER, entry.smp.snapshot().party.role)
        assertTrue(entry.config.smithingUpgrade.enabled && entry.config.enchantingLoop.enabled)

        verifyLifecycleV4Persistence(host, spawnedBot, entry)
        verifyStatusCommandAndTelemetry(cmd, sender, bukkitCmd, messages, host)

        val stopTargets = cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("smp", "stop", ""))
        assertTrue("CmdTrader" in stopTargets)
        cmd.onCommand(sender, bukkitCmd, "agent", arrayOf("smp", "stop", "CmdTrader"))
        assertTrue(messages.last().contains("Stopped SMP for CmdTrader"))
        assertNull(host.get("CmdTrader"))
        assertEquals(Role.WATCHER, SmpHostConfig.parseRole("WATCHER"))
        host.close()
    }

    private fun verifyTabCompletionAndInvalidRole(
        cmd: AgentCommand,
        sender: CommandSender,
        bukkitCmd: Command,
        messages: List<String>,
        host: SmpHost,
    ) {
        val topActions = cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("s"))
        assertTrue("smp" in topActions, "tab completion lists smp")
        val arg2 = cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("smp", ""))
        assertTrue("status" in arg2 && "stop" in arg2 && "CmdTrader" in arg2, "lists status, stop and bot name")
        val roles = cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("smp", "CmdTrader", ""))
        assertTrue(listOf("general", "farmer", "trader", "watcher").all { it in roles }, "lists all SMP roles")

        cmd.onCommand(sender, bukkitCmd, "agent", arrayOf("smp", "CmdTrader", "bogus"))
        assertTrue(messages.last().contains("Unknown SMP role"), "rejected bogus role: ${messages.last()}")
        assertNull(host.get("CmdTrader"))
    }

    private fun verifyLifecycleV4Persistence(
        host: SmpHost,
        spawnedBot: Bot,
        entry: SmpHost.ManagedBot,
    ) {
        val v4Entry = ShulkerEntry("pvp-kit-1", ShulkerKind.PVP_KIT, ShulkerLocation.ENDER_CHEST, itemCount = 14)
        entry.smp.restore(entry.smp.snapshot().copy(shulkerCatalog = listOf(v4Entry), savedAtTicks = 120L))
        host.died(spawnedBot)
        host.despawned(spawnedBot)
        val savedOnDisk = assertNotNull(SmpSnapshotCodec.load(entry.store.file))
        assertEquals(4, savedOnDisk.version)
        assertEquals(listOf(v4Entry), savedOnDisk.shulkerCatalog)

        host.spawned(spawnedBot)
        val afterRespawn = assertNotNull(host.get("CmdTrader"))
        assertTrue(afterRespawn.restoreCount >= 1, "BotListener.spawned restored persisted session")
        assertEquals(listOf(v4Entry), afterRespawn.smp.shulkerCatalog())
    }

    private fun verifyStatusCommandAndTelemetry(
        cmd: AgentCommand,
        sender: CommandSender,
        bukkitCmd: Command,
        messages: List<String>,
        host: SmpHost,
    ) {
        val statusTargets = cmd.onTabComplete(sender, bukkitCmd, "agent", arrayOf("smp", "status", ""))
        assertTrue("CmdTrader" in statusTargets, "status tab-completes active SMP bot")
        cmd.onCommand(sender, bukkitCmd, "agent", arrayOf("smp", "status"))
        assertTrue(messages.last().contains("CmdTrader [trader]"), "status lists all bots: ${messages.last()}")
        cmd.onCommand(sender, bukkitCmd, "agent", arrayOf("smp", "status", "CmdTrader"))
        val line = messages.last()
        assertTrue("shulkers=1(1k/0c)" in line && "prog=" in line, "detailed ops line: $line")
        val status = assertNotNull(host.statusOf("CmdTrader"))
        assertEquals(Role.TRADER, status.role)
        assertEquals(1, status.kitShulkers)
        assertEquals(1, host.statusAll().size)
    }

    private fun stubPlugin(): Plugin = Proxy.newProxyInstance(
        Plugin::class.java.classLoader,
        arrayOf(Plugin::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getLogger" -> Logger.getLogger("SmpPaperCommandLifecycleTest")
            "getName" -> "MinecraftAgentTest"
            "isEnabled" -> true
            else -> defaultReturn(method.returnType)
        }
    } as Plugin

    private fun stubWorld(): World = Proxy.newProxyInstance(
        World::class.java.classLoader,
        arrayOf(World::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getName" -> "world"
            "isChunkLoaded" -> true
            else -> defaultReturn(method.returnType)
        }
    } as World

    private fun stubSender(sink: MutableList<String>): CommandSender = Proxy.newProxyInstance(
        CommandSender::class.java.classLoader,
        arrayOf(CommandSender::class.java),
    ) { _, method, args ->
        if (method.name == "sendMessage" && args != null && args.isNotEmpty()) {
            when (val first = args[0]) {
                is String -> sink += first
                is Array<*> -> first.filterIsInstance<String>().forEach(sink::add)
            }
        }
        defaultReturn(method.returnType)
    } as CommandSender

    private class StubPlatform(private val level: Level) : Platform {
        override fun start(plugin: Plugin, bots: Bots) = Unit

        override fun spawn(plugin: Plugin, location: Location, name: String, skin: BotSkin?): BotBody {
            val uuid = UUID.nameUUIDFromBytes(name.toByteArray())
            val bukkitPlayer = Proxy.newProxyInstance(
                BukkitPlayer::class.java.classLoader,
                arrayOf(BukkitPlayer::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getUniqueId" -> uuid
                    "getName" -> name
                    "getLocation" -> location
                    "getWorld" -> location.world
                    "isValid" -> true
                    "isDead" -> false
                    else -> defaultReturn(method.returnType)
                }
            } as BukkitPlayer
            val agentPlayer = Proxy.newProxyInstance(
                Player::class.java.classLoader,
                arrayOf(Player::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getScoreboardName" -> name
                    "blockPosition" -> BlockPos(location.blockX, location.blockY, location.blockZ)
                    "isAlive" -> true
                    "level" -> level
                    else -> defaultReturn(method.returnType)
                }
            } as Player
            return StubBotBody(bukkitPlayer, level, agentPlayer)
        }

        override fun toAgent(entity: BukkitEntity): Entity = error("unused")
        override fun hold(bot: Bot, location: Location) = Unit
        override fun release(bot: Bot) = Unit
        override fun equip(entity: BukkitPlayer, slot: EquipmentSlot, item: ItemStack) = Unit
    }

    private class StubBotBody(
        override val entity: BukkitPlayer,
        override val level: Level,
        override val player: Player,
    ) : BotBody() {
        override var anchored: Boolean = false
        override var knockback: Boolean = true
        override var immortal: Boolean = false
        override var tabEntry: Boolean = false
        override var isShiftKeyDown: Boolean = false
        override var isSprinting: Boolean = false
        override val isOnGround: Boolean = true
        override val fallDistance: Float = 0f
        override val isBlocking: Boolean = false
        override var safeWalk: Boolean = false
        override val traits: BodyTraits = BodyTraits(exactSimulation = false)
        override val teleporter: Teleporter? = null
        override val isUsingItem: Boolean = false
        override val attackStrength: Float = 1f
        override val minAttackReach: Double = 0.0
        override val maxAttackReach: Double = 3.0
        override val isCombat1_8: Boolean = false
        override val containerMenu: ContainerMenu? = null

        override fun push(x: Double, y: Double, z: Double) = Unit
        override fun move(forward: Float, strafe: Float, jump: Boolean) = Unit
        override fun attack(target: BukkitEntity): Boolean = false
        override fun stopUsingItem() = Unit
        override fun launch(item: ItemStack): Projectile? = null
        override fun placeBlock(against: Block, face: BlockFace, item: ItemStack): Boolean = false
        override fun destroyProgress(block: Block): Float = 0f
        override fun showDestroyProgress(block: Block, progress: Float) = Unit
        override fun destroyBlock(block: Block): Boolean = false
        override fun useItemOn(block: Block, face: BlockFace, item: ItemStack): Boolean = false
        override fun useItem(item: ItemStack): Boolean = false
        override fun rotate(yRot: Float, xRot: Float) = Unit
        override fun teleport(x: Double, y: Double, z: Double, yRot: Float, xRot: Float) = Unit
        override fun remove() = Unit
        override fun press(input: Input, exact: Boolean) = Unit
        override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered = error("unused")
        override fun selectHotbarSlot(slot: Int) = Unit
        override fun releaseHotbarSlot() = Unit
        override fun startDestroy(pos: BlockPos, face: Direction): Boolean = false
        override fun continueDestroy(pos: BlockPos, face: Direction): Boolean = false
        override fun stopDestroy() = Unit
        override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean = false
        override fun useItem(hand: InteractionHand): Boolean = false
        override fun attack(target: Entity) = Unit
        override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = Unit
        override fun swing(hand: InteractionHand) = Unit
        override fun stab() = Unit
        override fun startUsingItem(hand: InteractionHand): Boolean = false
        override fun releaseUsingItem() = Unit
        override fun swapWithOffhand(inventorySlot: Int) = Unit
        override fun drop(inventorySlot: Int, wholeStack: Boolean) = Unit
        override fun takeFromContainer(containerSlot: Int) = Unit
        override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
        override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) = Unit
        override fun closeContainer() = Unit
    }

    private class MinimalLevel(private val dim: String) : Level {
        override val minY: Int = -64
        override val height: Int = 384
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
        override fun dimension(): String = dim
        override fun hasCeiling(): Boolean = dim == Level.NETHER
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
        fun defaultReturn(type: Class<*>): Any? = when (type) {
            Boolean::class.javaPrimitiveType -> false
            Int::class.javaPrimitiveType -> 0
            Long::class.javaPrimitiveType -> 0L
            Float::class.javaPrimitiveType -> 0f
            Double::class.javaPrimitiveType -> 0.0
            else -> null
        }
    }
}
