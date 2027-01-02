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

package net.ccbluex.agent.v1_8_8.spigot.smoke

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.natives.NativeSenses
import net.ccbluex.agent.v1_8_8.spigot.nativeRegistry
import net.minecraft.server.v1_8_R3.EntityCreeper
import org.bukkit.DyeColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftCreeper
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Creeper
import org.bukkit.entity.Sheep
import org.bukkit.inventory.ItemStack

private const val SPLASH_HEALING_2: Short = 16421

/**
 * What the native library should see of [body] with a full inventory and mobs around it, but does not.
 *
 * @agent claude-opus-5-6
 */
@OptIn(InternalAgentApi::class)
internal fun unseenBy(body: BotBody): List<String> {
    val at: Location = body.entity.location
    val inventory = body.entity.inventory
    inventory.clear()
    inventory.setItem(3, ItemStack(Material.DIAMOND_SWORD, 1, 20).apply { addEnchantment(Enchantment.DAMAGE_ALL, 5) })
    inventory.setItem(20, ItemStack(Material.POTION, 1, SPLASH_HEALING_2))
    inventory.setItem(30, ItemStack(Material.ENDER_PEARL, 12))
    inventory.boots = ItemStack(Material.IRON_BOOTS)
    inventory.heldItemSlot = 3
    val creeper = at.world.spawn(at.clone().add(2.0, 0.0, 0.0), Creeper::class.java)
    val sheep = at.world.spawn(at.clone().add(0.0, 0.0, 2.0), Sheep::class.java).apply { color = DyeColor.LIME }
    val item = at.world.dropItem(at.clone().add(-3.0, 0.0, 0.0), ItemStack(Material.GOLDEN_APPLE, 3, 1))
    EntityCreeper::class.java.getDeclaredField("fuseTicks").apply { isAccessible = true }
        .setInt((creeper as CraftCreeper).handle, 9)
    val near = body.player.level().getEntities(body.player, body.player.boundingBox.inflate(8.0)) { true }
    val seen = NativeSenses(nativeRegistry()).also { it.show(body.player, near) }.toString().lines()
    listOf(creeper, sheep, item).forEach { it.remove() }
    inventory.clear()
    return listOf(
        listOf("holds 3"),
        listOf("3: diamond_sword", "count: 1, damage: 20", "attack_damage: 14.25"),
        listOf("20: splash_potion", "kind: InstantHealth, amplifier: 1"),
        listOf("30: ender_pearl", "count: 12"),
        listOf("36: iron_boots"),
        listOf("creeper Entity { id: ${creeper.entityId},", "swell: 9"),
        listOf("sheep Entity { id: ${sheep.entityId},", "wool_color: Some(5)"),
        listOf("item Entity { id: ${item.entityId},", "count: 3", "living: None"),
    ).filter { parts -> seen.none { line -> parts.all { it in line } } }.map { it.toString() }
}
