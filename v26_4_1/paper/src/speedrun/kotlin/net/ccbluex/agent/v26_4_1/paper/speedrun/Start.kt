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
package net.ccbluex.agent.v26_4_1.paper.speedrun

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Where a run begins: what a player who got that far carries, still at the spawn of the world. Later splits are tried
 * on real terrain this way before the earlier ones get there on their own.
 *
 * @agent claude-opus-5-6
 */
internal enum class Start(private val items: Map<Material, Int>) {
    SPAWN(emptyMap()),
    PORTAL(
        mapOf(
            Material.IRON_PICKAXE to 1, Material.STONE_PICKAXE to 1, Material.STONE_AXE to 1, Material.SHIELD to 1,
            Material.WATER_BUCKET to 1, Material.OAK_PLANKS to 12, Material.STICK to 4,
            Material.FLINT_AND_STEEL to 1, Material.COBBLESTONE to 64, Material.BREAD to 16,
        ),
    ),
    NETHER(PORTAL.items + mapOf(Material.OBSIDIAN to 10, Material.BOW to 1, Material.ARROW to 32)),
    STRONGHOLD(
        PORTAL.items + mapOf(
            Material.ENDER_EYE to 14, Material.BOW to 1, Material.ARROW to 64, Material.WHITE_BED to 1,
            Material.RED_BED to 1, Material.BLUE_BED to 1, Material.LIME_BED to 1, Material.PINK_BED to 1,
        ),
    ),
    ;

    fun equip(player: Player) {
        for ((material, count) in items) player.inventory.addItem(ItemStack.of(material, count))
    }
}
