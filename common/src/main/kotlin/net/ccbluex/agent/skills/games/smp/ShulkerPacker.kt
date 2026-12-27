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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BooleanSupplier

/**
 * Shulker-box discovery, priority scoring and emergency packing helpers for [Evacuation] and [Stash].
 *
 * @agent gemini-4-neon
 */
internal object ShulkerPacker {

    private const val VAULT_CHEST_RADIUS = 6
    private const val MIN_PACKABLE_STACKS = 3

    fun isShulkerBox(stack: ItemStack): Boolean = !stack.isEmpty && stack.item.id.endsWith("shulker_box")

    fun isFilledShulkerBox(stack: ItemStack): Boolean = isShulkerBox(stack) && stack.containerItems.isNotEmpty()

    fun isEmptyShulkerBox(stack: ItemStack): Boolean = isShulkerBox(stack) && stack.containerItems.isEmpty()

    /**
     * Discovers every chest in the vault around [stash] (primary [StashState.chest] plus adjacent chests within
     * [VAULT_CHEST_RADIUS] blocks of [StashState.home]), ordered nearest to the player first.
     */
    fun discoverVaultChests(agent: Agent, stash: StashState): List<BlockPos> {
        val anchor = stash.home ?: stash.chest ?: return emptyList()
        val level = agent.body.level
        val found = LinkedHashSet<BlockPos>()
        stash.chest?.takeIf { level.isLoaded(it) && level.getBlockState(it).`is`(Blocks.CHEST) }?.let(found::add)
        for (dy in -2..2) {
            for (dx in -VAULT_CHEST_RADIUS..VAULT_CHEST_RADIUS) {
                for (dz in -VAULT_CHEST_RADIUS..VAULT_CHEST_RADIUS) {
                    val pos = anchor.offset(dx, dy, dz)
                    if (level.isLoaded(pos) && level.getBlockState(pos).`is`(Blocks.CHEST)) found += pos
                }
            }
        }
        val playerPos = agent.body.player.blockPosition()
        return found.sortedBy { it.distSqr(playerPos) }
    }

    /**
     * Places a carried empty shulker box on an adjacent open cell, packs the highest-value non-shulker valuables
     * into it, and mines the filled shulker box back into inventory; returns how many items were packed.
     */
    suspend fun packCarriedValuables(
        agent: Agent,
        senses: Senses,
        abort: BooleanSupplier,
        priorityOf: (ItemStack) -> Int,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        val inventory = agent.body.player.inventory
        val emptyShulkerSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            isEmptyShulkerBox(inventory.getItem(it))
        } ?: return 0
        val packableCount = (0 until Inventory.INVENTORY_SIZE).count { slot ->
            val stack = inventory.getItem(slot)
            !stack.isEmpty && !isShulkerBox(stack) && Stash.shouldStash(stack, slot, inventory, senses)
        }
        if (packableCount < MIN_PACKABLE_STACKS) return 0
        val spot = findShulkerPlaceSpot(agent, senses) ?: return 0
        if (!agent.placeBlock(emptyShulkerSlot, spot)) return 0
        val packed = loadPlacedShulker(agent, senses, spot, abort, priorityOf)
        if (!abort.asBoolean) {
            agent.dig(spot, forDrops = false)
            waitTicks(1)
        }
        return packed
    }

    private suspend fun loadPlacedShulker(
        agent: Agent,
        senses: Senses,
        spot: BlockPos,
        abort: BooleanSupplier,
        priorityOf: (ItemStack) -> Int,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        if (!agent.useBlock(spot) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var packed = 0
        val inventory = agent.body.player.inventory
        try {
            val ranked = menu.slots
                .filter { slot ->
                    slot.isPlayerInventory && slot.containerSlot < Inventory.INVENTORY_SIZE &&
                        !slot.item.isEmpty && !isShulkerBox(slot.item) &&
                        Stash.shouldStash(slot.item, slot.containerSlot, inventory, senses)
                }
                .sortedByDescending { priorityOf(it.item) }
            for (slot in ranked) {
                if (abort.asBoolean || senses.isCombatTagged || agent.body.containerMenu !== menu) break
                val hasSpace = menu.slots.any { !it.isPlayerInventory && it.item.isEmpty }
                if (!hasSpace) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = inventory.getItem(slot.containerSlot).count
                packed += (before - after).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return packed
    }

    private fun findShulkerPlaceSpot(agent: Agent, senses: Senses): BlockPos? {
        val level = agent.body.level
        val feet = agent.body.player.blockPosition()
        for (dir in Direction.Plane.HORIZONTAL) {
            val spot = feet.relative(dir)
            val below = spot.below()
            if (senses.canModify(spot) &&
                level.getBlockState(spot).canBeReplaced() &&
                level.getBlockState(spot.above()).canBeReplaced() &&
                level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
            ) {
                return spot
            }
        }
        return null
    }
}
