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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.terrain.hasRoom
import net.ccbluex.agent.skills.build.use
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BooleanSupplier

/**
 * @agent claude-opus-5-6
 */
internal val Inventory.stacks: List<ItemStack> get() = List(Inventory.INVENTORY_SIZE, ::getItem)

/**
 * @agent claude-opus-5-6
 */
internal val Inventory.freeSlots: Int get() = stacks.count { it.isEmpty }

/**
 * @agent claude-opus-5-6
 */
internal val Slot.isCarried: Boolean
    get() = isPlayerInventory && containerSlot < Inventory.INVENTORY_SIZE && !item.isEmpty

/**
 * @agent claude-opus-5-6
 */
internal val Slot.isOffered: Boolean get() = !isPlayerInventory && !item.isEmpty

/**
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.atContainer(
    pos: BlockPos,
    abort: BooleanSupplier,
    use: suspend (ContainerMenu) -> Int,
): Int {
    if (abort.asBoolean || !body.player.isAlive) return 0
    if (!useBlock(pos) { body.containerMenu != null || abort.asBoolean }) return 0
    val menu = body.containerMenu ?: return 0
    standStill()
    return try {
        use(menu).also { waitTicks(1) }
    } finally {
        if (body.containerMenu != null) body.closeContainer()
    }
}

/**
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.depositStacks(
    menu: ContainerMenu,
    abort: BooleanSupplier,
    limit: Int = Int.MAX_VALUE,
    wanted: (Slot) -> Boolean,
): Int = moveStacks(menu, menu.slots.filter { it.isCarried }, abort, limit, wanted) {
    menu.slots.any { !it.isPlayerInventory && it.item.isEmpty }
}

/**
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.withdrawStacks(
    menu: ContainerMenu,
    abort: BooleanSupplier,
    limit: Int = Int.MAX_VALUE,
    keepFree: Int = 0,
    priority: (ItemStack) -> Int = { 0 },
    wanted: (Slot) -> Boolean = { true },
): Int {
    val offered = menu.slots.filter { it.isOffered }.sortedByDescending { priority(it.item) }
    return moveStacks(menu, offered, abort, limit, wanted) { body.player.inventory.freeSlots > keepFree }
}

/**
 * @agent claude-opus-5-6
 */
private suspend fun Agent.moveStacks(
    menu: ContainerMenu,
    slots: List<Slot>,
    abort: BooleanSupplier,
    limit: Int,
    wanted: (Slot) -> Boolean,
    hasRoom: () -> Boolean,
): Int {
    var moved = 0
    for (slot in slots) {
        if (abort.asBoolean || !body.player.isAlive || body.containerMenu !== menu) break
        if (moved >= limit || !hasRoom()) break
        val before = slot.item.count
        if (before == 0 || !wanted(slot) || moved > 0 && moved + before > limit) continue
        body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
        waitTicks(1)
        val left = if (slot.isPlayerInventory) {
            body.player.inventory.getItem(slot.containerSlot).count
        } else {
            menu.slots.firstOrNull { it.index == slot.index }?.item?.count ?: 0
        }
        moved += (before - left).coerceAtLeast(0)
    }
    return moved
}
