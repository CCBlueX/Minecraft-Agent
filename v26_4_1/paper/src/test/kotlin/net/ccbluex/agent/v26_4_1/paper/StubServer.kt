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

import net.ccbluex.agent.bukkit.Bot
import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.bukkit.BotSkin
import net.ccbluex.agent.bukkit.Bots
import net.ccbluex.agent.bukkit.Platform
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.SnapshotFile
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpSnapshot
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.command.CommandSender
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Logger
import org.bukkit.entity.Entity as BukkitEntity
import org.bukkit.entity.Player as BukkitPlayer

private const val MOST_TICKS = 1_000
private const val TICK_MILLIS = 5L

/**
 * A server without players. Its bots count as spectators, so a game mode starts its session and then only waits.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class StubServer(level: Level = StubLevel()) {
    val plugin: Plugin = stub {
        when (it) {
            "getLogger" -> Logger.getLogger("StubServer")
            "getName" -> "MinecraftAgentTest"
            "isEnabled" -> true
            else -> null
        }
    }
    val bots = Bots(plugin, StubPlatform(level))
    private val world: World = stub {
        when (it) {
            "getName" -> "world"
            "isChunkLoaded" -> true
            else -> null
        }
    }

    fun spawn(name: String): Bot = bots.spawn(Location(world, 10.0, 64.0, 10.0), name)

    /**
     * Ticks the SMP bot until it has read its file and begun to play.
     *
     * @agent claude-opus-5-6
     */
    fun begin(bot: Bot): Smp {
        val smp = bot.game as Smp
        val agent = checkNotNull(bot.agent) { "${bot.name} has no body" }
        repeat(MOST_TICKS) {
            if (smp.session != null) return smp
            smp.tick(agent)
            Thread.sleep(TICK_MILLIS)
        }
        error("${bot.name} never began to play")
    }

    /**
     * Waits until every save asked for so far is on disk.
     *
     * @agent claude-opus-5-6
     */
    fun flush() {
        SnapshotFile(SmpSnapshot::class.java, File("unused")).flush()
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun stubSender(sink: MutableList<String>): CommandSender = Proxy.newProxyInstance(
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

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private class StubPlatform(private val level: Level) : Platform {
    override fun start(plugin: Plugin, bots: Bots) = Unit

    override fun spawn(plugin: Plugin, location: Location, name: String, skin: BotSkin?): BotBody {
        val entity: BukkitPlayer = stub {
            when (it) {
                "getUniqueId" -> UUID.nameUUIDFromBytes(name.toByteArray())
                "getName" -> name
                "getLocation" -> location
                "getWorld" -> location.world
                "isValid" -> true
                else -> null
            }
        }
        val player: Player = stub {
            when (it) {
                "getScoreboardName" -> name
                "blockPosition" -> BlockPos(location.blockX, location.blockY, location.blockZ)
                "isAlive" -> true
                "level" -> level
                else -> null
            }
        }
        return StubBotBody(entity, level, player)
    }

    override fun toAgent(entity: BukkitEntity): Entity = error("unused")
    override fun hold(bot: Bot, location: Location) = Unit
    override fun release(bot: Bot) = Unit
    override fun equip(entity: BukkitPlayer, slot: EquipmentSlot, item: ItemStack) = Unit
}

/**
 * An interface whose methods return what [answer] has for their name, else nothing.
 *
 * @agent claude-opus-5-6
 */
private inline fun <reified T> stub(crossinline answer: (String) -> Any?): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> answer(method.name) ?: defaultReturn(method.returnType) } as T

/**
 * @agent gemini-4-neon
 */
private fun defaultReturn(type: Class<*>): Any? = when (type) {
    Boolean::class.javaPrimitiveType -> false
    Int::class.javaPrimitiveType -> 0
    Long::class.javaPrimitiveType -> 0L
    Float::class.javaPrimitiveType -> 0f
    Double::class.javaPrimitiveType -> 0.0
    else -> null
}
