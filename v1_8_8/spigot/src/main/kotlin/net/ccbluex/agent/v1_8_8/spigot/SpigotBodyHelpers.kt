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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.v1_8_8.spigot.body.BotPlayer
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ContainerInput
import net.minecraft.server.v1_8_R3.BlockPosition
import net.minecraft.server.v1_8_R3.EnumDirection
import net.minecraft.server.v1_8_R3.PlayerInventory
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.craftbukkit.v1_8_R3.inventory.CraftItemStack
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack
import org.bukkit.inventory.ItemStack as BukkitItemStack

private const val MAX_INTERACT_DISTANCE_SQR = 64.0
private const val HOTBAR_MENU_START = 36
private const val ARMOR_INVENTORY_START = 36
private const val ARMOR_INVENTORY_END = 39
private const val ARMOR_MENU_FEET = 8

/**
 * Converts a library [BlockPos] to a 1.8 NMS [BlockPosition].
 *
 * @agent gemini-4-neon
 */
internal fun BlockPos.toMinecraft(): BlockPosition = BlockPosition(x, y, z)

/**
 * Converts a library [Direction] to a 1.8 NMS [EnumDirection].
 *
 * @agent gemini-4-neon
 */
internal fun Direction.toMinecraft(): EnumDirection = EnumDirection.valueOf(name)

/**
 * Builds a center-of-face [BlockHitResult] for interacting with this Bukkit block on [face].
 *
 * @agent gemini-4-neon
 */
internal fun Block.toAgentHit(face: BlockFace): BlockHitResult {
    val pos = BlockPos(x, y, z)
    val direction = Direction.valueOf(face.name)
    val point = Vec3.atCenterOf(pos).add(direction.stepX * 0.5, direction.stepY * 0.5, direction.stepZ * 0.5)
    return BlockHitResult(point, direction, pos, false)
}

/**
 * Checks whether [pos] is within world height, border, spawn protection and vanilla reach for [BotPlayer].
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.canInteractWith(pos: BlockPosition): Boolean {
    if (pos.y !in 0 until LevelView.WORLD_HEIGHT) return false
    if (!world.worldBorder.a(pos) || !world.a(this, pos)) return false
    return e(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5) < MAX_INTERACT_DISTANCE_SQR
}

/**
 * Sets hotbar [slot] on [BotPlayer], cancelling any active item use if the slot changes.
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.holdSlot(slot: Int) {
    require(slot in 0 until PlayerInventory.getHotbarSize()) { "Not a hotbar slot: $slot" }
    if (inventory.itemInHandIndex == slot) return
    if (bS()) bV()
    inventory.itemInHandIndex = slot
}

/**
 * Puts a copy of Bukkit [item] into the main hand of [BotPlayer] and returns the NMS stack.
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.holdInMainHand(item: BukkitItemStack): McItemStack {
    val stack = CraftItemStack.asNMSCopy(item)
    inventory.setItem(inventory.itemInHandIndex, stack)
    return stack
}

/**
 * Clicks a slot on the player's own inventory container mapped from player inventory index [inventorySlot].
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.clickOwnSlot(inventorySlot: Int, button: Int, type: ContainerInput) {
    val container = defaultContainer
    val slot = playerInventoryMenuSlot(inventorySlot)
    if (slot !in container.c.indices) return
    container.clickItem(slot, button, type.ordinal, this)
    container.b()
}

private fun playerInventoryMenuSlot(inventorySlot: Int): Int {
    val hotbarSize = PlayerInventory.getHotbarSize()
    return when (inventorySlot) {
        in 0 until hotbarSize -> HOTBAR_MENU_START + inventorySlot
        in hotbarSize until ARMOR_INVENTORY_START -> inventorySlot
        in ARMOR_INVENTORY_START..ARMOR_INVENTORY_END -> ARMOR_MENU_FEET - (inventorySlot - ARMOR_INVENTORY_START)
        else -> throw IllegalArgumentException("Not an inventory slot: $inventorySlot")
    }
}
