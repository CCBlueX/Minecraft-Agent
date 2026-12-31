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

package net.ccbluex.agent.v26_4_1.paper.body

import io.papermc.paper.event.player.PlayerTrackEntityEvent
import net.ccbluex.agent.bukkit.Bots
import org.bukkit.craftbukkit.entity.CraftEntity
import org.bukkit.craftbukkit.entity.CraftPlayer
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier
import java.util.EnumMap
import java.util.IdentityHashMap

/**
 * Paper's events as they concern bot bodies beyond what every platform handles: who sees them and their shield blocks.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class PaperEvents(private val bots: Bots) : Listener {

    @Suppress("DEPRECATION")
    private val blocked = IdentityHashMap<EntityDamageByEntityEvent, EnumMap<DamageModifier, Double>>()

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTrack(event: PlayerTrackEntityEvent) {
        val bot = (event.entity as CraftEntity).handle as? BotPlayer ?: return
        bot.trackedBy((event.player as CraftPlayer).handle)
    }

    /**
     * @agent gemini-4-neon
     */
    @Suppress("DEPRECATION")
    @EventHandler(priority = EventPriority.LOWEST)
    fun onBlockedHit(event: EntityDamageByEntityEvent) {
        if (!event.isApplicable(DamageModifier.BLOCKING) || event.getDamage(DamageModifier.BLOCKING) >= 0) return
        if (!bots.isBot(event.entity)) return
        val saved = EnumMap<DamageModifier, Double>(DamageModifier::class.java)
        for (modifier in DamageModifier.entries) {
            if (event.isApplicable(modifier)) saved[modifier] = event.getDamage(modifier)
        }
        blocked[event] = saved
    }

    /**
     * @agent gemini-4-neon
     */
    @Suppress("DEPRECATION")
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onBlockedHitStripped(event: EntityDamageByEntityEvent) {
        val modifiers = blocked.remove(event) ?: return
        if (event.getDamage(DamageModifier.BLOCKING) < 0) return
        for ((modifier, damage) in modifiers) event.setDamage(modifier, damage)
    }
}
