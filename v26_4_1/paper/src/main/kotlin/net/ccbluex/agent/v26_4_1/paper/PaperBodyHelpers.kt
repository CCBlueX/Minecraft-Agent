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

import net.ccbluex.agent.v26_4_1.paper.body.BotPlayer
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.craftbukkit.block.CraftBlock
import org.bukkit.craftbukkit.inventory.CraftItemStack
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import org.bukkit.inventory.ItemStack as BukkitItemStack

/**
 * Converts a Bukkit block to its NMS [BlockPos].
 *
 * @agent gemini-4-neon
 */
internal fun Block.blockPos(): BlockPos = BlockPos(x, y, z)

/**
 * Builds a center-of-face [BlockHitResult] for interacting with this block on [face].
 *
 * @agent gemini-4-neon
 */
internal fun Block.hitOn(face: BlockFace): BlockHitResult {
    val direction = requireNotNull(CraftBlock.blockFaceToNotch(face)) { "Not a block face: $face" }
    val pos = blockPos()
    val point = Vec3.atCenterOf(pos).add(direction.stepX * 0.5, direction.stepY * 0.5, direction.stepZ * 0.5)
    return BlockHitResult(point, direction, pos, false)
}

/**
 * Selects hotbar [slot] on [BotPlayer] as if a client sent a held-slot change packet.
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.holdSlot(slot: Int) {
    if (inventory.selectedSlot == slot) return
    if (usedItemHand == InteractionHand.MAIN_HAND) stopUsingItem()
    inventory.selectedSlot = slot
}

/**
 * Copies [item] into the main hand of [BotPlayer] and returns the NMS stack.
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.holdInMainHand(item: BukkitItemStack): ItemStack {
    val stack = CraftItemStack.asNMSCopy(item)
    setItemInHand(InteractionHand.MAIN_HAND, stack)
    return stack
}

/**
 * Executes a server-side block interaction with [hand] and [hit], recording touched positions via [touch].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun BotPlayer.performUseItemOn(
    hand: InteractionHand,
    hit: BlockHitResult,
    touch: (AgentBlockPos) -> Unit,
): Boolean {
    val level = level()
    val stack = getItemInHand(hand)
    val pos = hit.blockPos
    if (!stack.isItemEnabled(level.enabledFeatures()) || !isWithinBlockInteractionRange(pos, 1.0)) {
        return false
    }
    if (pos.y > level.maxY || pos.y < level.minY) return false
    if (level.server.isUnderSpawnProtection(level, pos, this) || !level.mayInteract(this, pos)) return false
    val animation = stack.interactAnimation
    val result = gameMode.useItemOn(this, level, stack, hand, hit)
    touch(pos.toAgent())
    touch(pos.relative(hit.direction).toAgent())
    if (result is InteractionResult.Success && result.shouldSwing()) {
        swingAndResetAttackStrength(hand, animation, false)
    }
    return result.consumesAction()
}

/**
 * Executes a server-side air/item use in [hand].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun BotPlayer.performUseItem(hand: InteractionHand): Boolean {
    val level = level()
    val stack = getItemInHand(hand)
    if (stack.isEmpty || !stack.isItemEnabled(level.enabledFeatures())) return false
    val animation = stack.interactAnimation
    val result = gameMode.useItem(this, level, stack, hand)
    if (result is InteractionResult.Success && result.shouldSwing()) {
        swingAndResetAttackStrength(hand, animation, false)
    }
    return result.consumesAction()
}

/**
 * Places [item] against [face] of [against], firing standard use hooks and recording touched blocks via [touch].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun BotPlayer.performPlaceBlock(
    against: Block,
    face: BlockFace,
    item: BukkitItemStack,
    touch: (AgentBlockPos) -> Unit,
): Boolean {
    if (item.type.isAir) return false
    val hit = against.hitOn(face)
    val result = holdInMainHand(item).useOn(UseOnContext(this, InteractionHand.MAIN_HAND, hit))
    touch(hit.blockPos.toAgent())
    touch(hit.blockPos.relative(hit.direction).toAgent())
    if (!result.consumesAction()) return false
    swingHand(InteractionHand.MAIN_HAND)
    return true
}

private const val JAB_COOLDOWN_TICKS = 5

/**
 * Executes a spear jab on [BotPlayer] if the held item supports piercing attacks and is off cooldown.
 *
 * @agent gemini-4-neon
 */
internal fun BotPlayer.performJab(): Boolean {
    val item = mainHandItem
    val piercing = item.get(DataComponents.PIERCING_WEAPON) ?: return false
    if (cannotAttackWithItem(item, JAB_COOLDOWN_TICKS)) return false
    piercing.attack(this, EquipmentSlot.MAINHAND)
    return true
}
