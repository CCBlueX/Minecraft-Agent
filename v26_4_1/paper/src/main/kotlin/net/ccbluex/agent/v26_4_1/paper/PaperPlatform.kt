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
import net.ccbluex.agent.v26_4_1.defineFuels
import net.ccbluex.agent.v26_4_1.defineGameTypes
import net.ccbluex.agent.v26_4_1.lastingRegistry
import net.ccbluex.agent.v26_4_1.paper.body.BlockFeed
import net.ccbluex.agent.v26_4_1.paper.body.PaperEvents
import net.ccbluex.agent.v26_4_1.paper.body.spawnBotPlayer
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.SectionPos
import org.bukkit.Location
import org.bukkit.craftbukkit.CraftServer
import org.bukkit.craftbukkit.entity.CraftEntity
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import net.ccbluex.agent.world.entity.Entity as AgentEntity

/**
 * Paper 26.4.1: bodies of [PaperBody], chunk tickets for minigame bots.
 *
 * @agent claude-opus-5-5
 */
internal class PaperPlatform : Platform {

    private var chunkHolds: ChunkHolds? = null

    /**
     * @agent claude-opus-5-6
     */
    override fun start(plugin: Plugin, bots: Bots) {
        defineGameTypes()
        defineFuels(Furnace((plugin.server as CraftServer).server)::burnTicks)
        chunkHolds = ChunkHolds(plugin)
        val pluginManager = plugin.server.pluginManager
        pluginManager.registerEvents(PaperEvents(bots), plugin)
        pluginManager.registerEvents(BlockFeed(bots), plugin)
    }

    /**
     * @agent claude-opus-5-6
     */
    override fun prepare() {
        lastingRegistry().prepare()
    }

    override fun spawn(plugin: Plugin, location: Location, name: String, skin: BotSkin?): BotBody =
        PaperBody(spawnBotPlayer(plugin, location, name, skin))

    override fun toAgent(entity: Entity): AgentEntity = (entity as CraftEntity).handle.toAgent()

    /**
     * @agent gemini-4-neon
     */
    override fun hold(bot: Bot, location: Location) {
        chunkHolds?.hold(
            bot,
            location.world,
            SectionPos.blockToSectionCoord(location.blockX),
            SectionPos.blockToSectionCoord(location.blockZ),
        )
    }

    override fun release(bot: Bot) {
        chunkHolds?.release(bot)
    }

    override fun equip(entity: Player, slot: EquipmentSlot, item: ItemStack) {
        entity.equipment.setItem(slot, item)
    }
}
