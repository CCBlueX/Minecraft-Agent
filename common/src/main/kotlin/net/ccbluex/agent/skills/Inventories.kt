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

package net.ccbluex.agent.skills

import net.ccbluex.agent.navigation.PlaceableBlocks
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * The hotbar slot items from the rest of the inventory are swapped into to be held.
 */
internal const val SCRATCH_SLOT = 8

/**
 * Slots that hold items the agent carries: the main inventory and the offhand.
 */
internal val CARRIED_SLOTS: IntArray = IntArray(Inventory.INVENTORY_SIZE) { it } + Inventory.SLOT_OFFHAND

/**
 * Whether this stack is a regular or enchanted golden apple.
 *
 * @agent gemini-4-neon
 */
internal val ItemStack.isGoldenApple: Boolean
    get() = `is`(Items.GOLDEN_APPLE) || `is`(Items.ENCHANTED_GOLDEN_APPLE)

/**
 * Whether at least part of [stack] fits into the main inventory.
 *
 * @agent gemini-4-neon
 */
internal fun Inventory.fits(stack: ItemStack): Boolean =
    !stack.isEmpty && (0 until Inventory.INVENTORY_SIZE).any { slot ->
        val held = getItem(slot)
        held.isEmpty || ItemStack.isSameItemSameComponents(held, stack) && held.count < held.maxStackSize
    }

/**
 * @agent claude-opus-5-5
 */
internal fun Inventory.count(match: ItemMatch): Int =
    CARRIED_SLOTS.sumOf { slot -> getItem(slot).let { if (match.matches(it)) it.count else 0 } }

/**
 * The first slot holding a match, hotbar first; -1 for none.
 */
internal fun Inventory.slotOf(match: ItemMatch): Int = CARRIED_SLOTS.firstOrNull { match.matches(getItem(it)) } ?: -1

/**
 * The slot whose stack scores best by [score], ignoring stacks scoring 0 or less; -1 for none.
 */
internal fun Inventory.bestSlot(score: (ItemStack) -> Double): Int {
    var best = -1
    var bestScore = 0.0
    for (slot in CARRIED_SLOTS) {
        val value = score(getItem(slot))
        if (value > bestScore) {
            best = slot
            bestScore = value
        }
    }
    return best
}

/**
 * Whether the stack is a block to bridge and build with.
 */
internal fun isBuildingBlock(stack: ItemStack): Boolean = !stack.isEmpty && PlaceableBlocks.DEFAULT.isPlaceable(stack)

internal fun Inventory.buildingBlocks(): Int = count { isBuildingBlock(it) && it.item !in KEPT_BLOCKS }

/**
 * The first slot holding blocks to build with, hotbar first; wood only without others, as it is for crafting, and
 * never obsidian or gold. Null for none.
 *
 * @agent claude-opus-5-6
 */
internal fun Inventory.buildingBlockSlot(blocks: PlaceableBlocks = PlaceableBlocks.DEFAULT): Int? =
    (0 until Inventory.INVENTORY_SIZE)
        .filter { slot -> getItem(slot).let { !it.isEmpty && blocks.isPlaceable(it) && it.item !in KEPT_BLOCKS } }
        .minByOrNull { slot -> if (blocks.isUnfavourable(getItem(slot))) 1 else 0 }

/**
 * [buildingBlockSlot] of the blocks the navigator's options let the agent place.
 *
 * @agent claude-opus-5-6
 */
internal fun Agent.buildingSlot(): Int? =
    body.player.inventory.buildingBlockSlot(navigator.options.placeableBlocks)

private val KEPT_BLOCKS by lazy { setOf(Items.OBSIDIAN, Items.GOLD_BLOCK) }

/**
 * Selects the item in inventory [slot] in the main hand: a hotbar slot directly, another one after swapping it
 * into [SCRATCH_SLOT]. The body keeps it selected until [AgentBody.releaseHotbarSlot]; the hotbar slot it is in.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun AgentBody.hold(slot: Int): Int {
    val hotbar = if (slot in 0 until Inventory.SELECTION_SIZE) {
        slot
    } else {
        swapWithHotbar(slot, SCRATCH_SLOT)
        SCRATCH_SLOT
    }
    selectHotbarSlot(hotbar)
    return hotbar
}

/**
 * [AgentBody.hold] for skills that wait: an item from outside the hotbar is swapped in once the player [standStill]s,
 * as a player stops to open the inventory for it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Agent.hold(slot: Int): Int {
    if (slot !in 0 until Inventory.SELECTION_SIZE) standStill()
    return body.hold(slot)
}

/**
 * Lets go of the movement keys until a click in the inventory goes out as a player's does: no key held the tick
 * before and no sprint. Gives up after a second, as a push or a fall may keep the player moving.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Agent.standStill() {
    takeMovement()
    tickConditional(20) { takeMovement(); navigator.canClickInventory }
}
