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

import org.bukkit.Axis
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Orientable
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Where a run begins: what a player who got that far carries, at the spawn of the world or in its nearest cave. Later splits are tried
 * on real terrain this way before the earlier ones get there on their own.
 *
 * @agent claude-opus-5-6
 */
internal enum class Start(private val items: Map<Material, Int>) {
    SPAWN(emptyMap()),
    CAVE(
        mapOf(
            Material.STONE_PICKAXE to 2, Material.STONE_SWORD to 1, Material.OAK_PLANKS to 16, Material.STICK to 4,
            Material.COBBLESTONE to 48, Material.BREAD to 4,
        ),
    ),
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
        when (this) {
            CAVE -> enterCave(player)
            NETHER -> lightPortal(player.location.add(PORTAL_DISTANCE, 0.0, 0.0))
            else -> Unit
        }
    }

    private fun lightPortal(corner: Location) {
        val lit = Material.NETHER_PORTAL.createBlockData { (it as Orientable).axis = Axis.Z }
        for (y in -1..3) {
            for (z in 0..3) {
                val isFrame = y == -1 || y == 3 || z == 0 || z == 3
                val block = corner.clone().add(0.0, y.toDouble(), z.toDouble()).block
                block.setBlockData(if (isFrame) Material.OBSIDIAN.createBlockData() else lit, false)
                block.getRelative(BlockFace.WEST).setType(if (y == -1) Material.OBSIDIAN else Material.AIR, false)
            }
        }
    }

    private companion object {
        const val PORTAL_DISTANCE = 3.0
    }
}
