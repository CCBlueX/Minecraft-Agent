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

import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * A station's menu: [size] slots, then the player's inventory, with the clicks of the game.
 *
 * @agent claude-opus-5-6
 */
internal abstract class MockStation(
    protected val server: MockSmpServer,
    size: Int,
    private val resultSlot: Int = -1,
    private val keepsItems: Boolean = false,
) {
    protected val items = Array<McItemStack>(size) { McItemStack.EMPTY }
    protected var carried: McItemStack = McItemStack.EMPTY

    protected open val slotCount: Int get() = items.size

    protected abstract fun view(): ContainerMenu

    protected open fun changed() = Unit

    protected open fun takeResult(type: ContainerInput) = Unit

    open fun open(): ContainerMenu {
        close()
        return view()
    }

    fun click(slot: Int, button: Int, type: ContainerInput) {
        when {
            slot < 0 -> carried = McItemStack.EMPTY
            slot == resultSlot -> if (!items[slot].isEmpty) takeResult(type)
            type == ContainerInput.QUICK_MOVE -> if (slot < slotCount) server.mcPlayer.inventory.add(items[slot])
            slot < slotCount + Inventory.INVENTORY_SIZE -> pickup(slot, button)
        }
        changed()
    }

    open fun close() {
        if (!keepsItems) {
            for (slot in items.indices) {
                if (slot != resultSlot) server.mcPlayer.inventory.add(items[slot])
                items[slot] = McItemStack.EMPTY
            }
        }
        server.mcPlayer.inventory.add(carried)
        carried = McItemStack.EMPTY
        changed()
    }

    fun getSlot(slot: Int): McItemStack =
        if (slot < slotCount) items[slot] else server.mcPlayer.inventory.getItem(slot - slotCount)

    fun setSlot(slot: Int, stack: McItemStack) {
        if (slot < slotCount) items[slot] = stack else server.mcPlayer.inventory.setItem(slot - slotCount, stack)
    }

    private fun pickup(slot: Int, button: Int) {
        val current = getSlot(slot)
        val isSingle = button == 1
        when {
            carried.isEmpty -> carried = current.split(if (isSingle) (current.count + 1) / 2 else current.count)
            current.isEmpty -> setSlot(slot, carried.split(if (isSingle) 1 else carried.count))
            McItemStack.isSameItemSameComponents(current, carried) -> {
                val moved = minOf(if (isSingle) 1 else carried.count, current.maxStackSize - current.count)
                current.grow(moved.coerceAtLeast(0))
                carried.shrink(moved.coerceAtLeast(0))
            }
            else -> {
                setSlot(slot, carried)
                carried = current
            }
        }
    }

    protected open inner class View : ContainerMenu {
        override val slots: List<Slot> get() = server.menuSlots(items.take(slotCount))
        override val carried: ItemStack get() = this@MockStation.carried.toAgent()
    }
}

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.menuSlots(top: List<McItemStack>): List<Slot> =
    top.mapIndexed { slot, stack -> MockSlot(slot, stack.toAgent(), false, slot) } +
        List(Inventory.INVENTORY_SIZE) {
            MockSlot(top.size + it, mcPlayer.inventory.getItem(it).toAgent(), true, it)
        }

/**
 * @agent claude-opus-5-6
 */
private class MockSlot(
    override val index: Int,
    override val item: ItemStack,
    override val isPlayerInventory: Boolean,
    override val containerSlot: Int,
) : Slot
