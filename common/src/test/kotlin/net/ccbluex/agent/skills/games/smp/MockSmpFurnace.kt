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
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Simulated smoker/furnace menu backing [MockSmpMenus] for kelp drying, auto-refueling and hopper-fed collection
 * chest benchmarks.
 *
 * @agent gemini-4-neon
 */
internal class MockSmpFurnace(private val server: MockSmpServer) {

    private val slots = Array(3) { McItemStack.EMPTY }
    private var carried: McItemStack = McItemStack.EMPTY
    private var isSmoker = false
    private var progress = 0
    internal var stationPos: BlockPos? = null

    fun setSlot(index: Int, stack: McItemStack) {
        slots[index] = stack
    }

    fun getSlot(index: Int): McItemStack = slots[index]

    fun open(smoker: Boolean, pos: BlockPos? = null): FurnaceMenu {
        isSmoker = smoker
        if (pos != null) stationPos = pos
        progress = 0
        return object : FurnaceMenu {
            override val slots: List<Slot>
                get() = buildList {
                    for (i in this@MockSmpFurnace.slots.indices) {
                        add(FurnaceSlot(i, this@MockSmpFurnace.slots[i].toAgent(), false, i))
                    }
                    for (inv in 0 until 36) {
                        add(
                            FurnaceSlot(
                                this@MockSmpFurnace.slots.size + inv,
                                server.mcPlayer.inventory.getItem(inv).toAgent(),
                                true,
                                inv,
                            ),
                        )
                    }
                }
            override val carried: ItemStack get() = this@MockSmpFurnace.carried.toAgent()
        }
    }

    fun tick() {
        val input = slots[0]
        val fuel = slots[1]
        val outputItem = smeltedOutput(input)
        if (!input.isEmpty && !fuel.isEmpty && outputItem != null) {
            progress++
            val speed = if (isSmoker) 3 else 6
            if (progress >= speed) {
                progress = 0
                input.shrink(1)
                val result = slots[2]
                if (result.isEmpty) {
                    slots[2] = McItemStack(outputItem.toMinecraft(), 1)
                } else if (result.item == outputItem.toMinecraft()) {
                    result.grow(1)
                }
            }
        } else {
            progress = 0
        }
        drainToHopperChest()
    }

    private fun smeltedOutput(input: McItemStack) = when (input.item.toAgent()) {
        Items.KELP -> Items.DRIED_KELP
        Items.RAW_IRON -> Items.IRON_INGOT
        NetheriteCrafting.ANCIENT_DEBRIS -> NetheriteCrafting.NETHERITE_SCRAP
        else -> null
    }

    private fun drainToHopperChest() {
        val pos = stationPos ?: return
        val result = slots[2]
        if (result.isEmpty) return
        val hopperPos = pos.below()
        val hopperState = server.world.getBlockState(hopperPos)
        if (hopperState.block.id != "minecraft:hopper") return
        val facing = hopperState.getOptionalValue(BlockStateProperties.FACING) ?: Direction.DOWN
        val chestPos = hopperPos.relative(facing)
        if (!server.world.getBlockState(chestPos).`is`(Blocks.CHEST)) return
        val chestSlots = server.chests.computeIfAbsent(chestPos) { Array(27) { McItemStack.EMPTY } }
        val existing = chestSlots.firstOrNull { !it.isEmpty && it.item == result.item && it.count < it.maxStackSize }
        if (existing != null) {
            existing.grow(1)
            result.shrink(1)
            return
        }
        val emptyIdx = chestSlots.indexOfFirst { it.isEmpty }
        if (emptyIdx >= 0) {
            chestSlots[emptyIdx] = McItemStack(result.item, 1)
            result.shrink(1)
        }
    }

    fun handleClick(slotIndex: Int, button: Int, type: ContainerInput) {
        if (slotIndex < 0) {
            carried = McItemStack.EMPTY
            return
        }
        if (type == ContainerInput.QUICK_MOVE && slotIndex == 2) {
            val res = slots[2]
            if (!res.isEmpty) {
                server.mcPlayer.inventory.add(res.copy())
                slots[2] = McItemStack.EMPTY
            }
            return
        }
        if (slotIndex < slots.size) {
            clickStationSlot(slotIndex, button)
            return
        }
        val invSlot = slotIndex - slots.size
        val prev = server.mcPlayer.inventory.getItem(invSlot)
        server.mcPlayer.inventory.setItem(invSlot, carried)
        carried = prev
    }

    private fun clickStationSlot(slotIndex: Int, button: Int) {
        if (button == 1 && !carried.isEmpty) {
            val cur = slots[slotIndex]
            if (cur.isEmpty) {
                slots[slotIndex] = carried.split(1)
            } else if (cur.item == carried.item) {
                carried.shrink(1)
                cur.grow(1)
            }
            return
        }
        val prev = slots[slotIndex]
        slots[slotIndex] = carried
        carried = prev
    }

    private class FurnaceSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
