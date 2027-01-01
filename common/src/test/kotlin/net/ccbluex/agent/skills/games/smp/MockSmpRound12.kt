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
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.GrindstoneMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.enchantment.ItemEnchantments
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Round 12 mock-server extensions: Grindstone disenchanting & XP orb recycling ([GrindstoneMenu]) plus stasis-chamber
 * trapdoor close callbacks.
 *
 * @agent gemini-4-neon
 */
internal class MockSmpRound12(private val server: MockSmpServer) {

    var grindstoneOpsCompleted: Int = 0
    var trapdoorsClosed: Int = 0
    var xpLevelsPerItem: Int = 4
    var onStasisClosed: ((BlockPos) -> Unit)? = null

    private val grindSlots = Array(3) { McItemStack.EMPTY }
    private var grindCarried: McItemStack = McItemStack.EMPTY

    fun openGrindstone(): GrindstoneMenu {
        grindSlots.fill(McItemStack.EMPTY)
        grindCarried = McItemStack.EMPTY
        return object : GrindstoneMenu {
            override val carried: ItemStack get() = grindCarried.toAgent()
            override val slots: List<Slot> get() = buildMenuSlots()
        }
    }

    fun handleGrindstoneClick(slotIndex: Int, type: ContainerInput) {
        when {
            slotIndex < 0 -> grindCarried = McItemStack.EMPTY
            slotIndex == GrindstoneMenu.RESULT_SLOT -> completeGrindstoneOp()
            type == ContainerInput.QUICK_MOVE -> quickMoveGrindstoneSlot(slotIndex)
            else -> swapGrindstoneSlot(slotIndex)
        }
    }

    private fun quickMoveGrindstoneSlot(slotIndex: Int) {
        if (slotIndex in 0..1 && !grindSlots[slotIndex].isEmpty) {
            server.mcPlayer.inventory.add(grindSlots[slotIndex].copy())
            grindSlots[slotIndex] = McItemStack.EMPTY
        }
        recomputeGrindstone()
    }

    private fun swapGrindstoneSlot(slotIndex: Int) {
        val inTop = slotIndex in 0..2
        val invSlot = slotIndex - 3
        if (!inTop && invSlot !in 0 until Inventory.INVENTORY_SIZE) return
        val current = if (inTop) grindSlots[slotIndex] else server.mcPlayer.inventory.getItem(invSlot)
        val nextSlot = if (grindCarried.isEmpty) McItemStack.EMPTY else grindCarried.copy()
        val nextCarried = if (grindCarried.isEmpty || !current.isEmpty) current.copy() else McItemStack.EMPTY
        if (inTop) grindSlots[slotIndex] = nextSlot else server.mcPlayer.inventory.setItem(invSlot, nextSlot)
        grindCarried = nextCarried
        recomputeGrindstone()
    }

    fun closeGrindstone() {
        for (i in 0..1) {
            if (!grindSlots[i].isEmpty) {
                server.mcPlayer.inventory.add(grindSlots[i].copy())
                grindSlots[i] = McItemStack.EMPTY
            }
        }
        grindSlots[GrindstoneMenu.RESULT_SLOT] = McItemStack.EMPTY
        if (!grindCarried.isEmpty) {
            server.mcPlayer.inventory.add(grindCarried.copy())
            grindCarried = McItemStack.EMPTY
        }
    }

    fun onTrapdoorToggled(pos: BlockPos, nowOpen: Boolean) {
        if (!nowOpen) {
            trapdoorsClosed++
            onStasisClosed?.invoke(pos)
        }
    }

    private fun recomputeGrindstone() {
        val top = grindSlots[GrindstoneMenu.INPUT_SLOT]
        val bot = grindSlots[GrindstoneMenu.ADDITIONAL_SLOT]
        grindSlots[GrindstoneMenu.RESULT_SLOT] = McItemStack.EMPTY
        val source = when {
            !top.isEmpty && bot.isEmpty -> top
            top.isEmpty && !bot.isEmpty -> bot
            else -> return
        }
        val agentStack = source.toAgent()
        val isBook = agentStack.`is`(VillagerHall.ENCHANTED_BOOK)
        val hasRemovable = if (isBook) {
            agentStack.storedEnchantments.keys.any { !it.id.contains("curse") }
        } else {
            agentStack.enchantments.keys.any { !it.id.contains("curse") }
        }
        if (!hasRemovable) return
        val blank = if (isBook) {
            McItemStack(VillagerHall.BOOK.toMinecraft(), 1)
        } else {
            source.copy().apply { set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY) }
        }
        grindSlots[GrindstoneMenu.RESULT_SLOT] = blank
    }

    private fun completeGrindstoneOp() {
        val result = grindSlots[GrindstoneMenu.RESULT_SLOT]
        if (result.isEmpty) return
        server.mcPlayer.inventory.add(result.copy())
        grindSlots[GrindstoneMenu.INPUT_SLOT] = McItemStack.EMPTY
        grindSlots[GrindstoneMenu.ADDITIONAL_SLOT] = McItemStack.EMPTY
        grindSlots[GrindstoneMenu.RESULT_SLOT] = McItemStack.EMPTY
        server.mcPlayer.experienceLevel += xpLevelsPerItem
        grindstoneOpsCompleted++
    }

    private fun buildMenuSlots(): List<Slot> = buildList {
        for (i in grindSlots.indices) add(GrindSlot(i, grindSlots[i].toAgent(), false, i))
        for (inv in 0 until Inventory.INVENTORY_SIZE) {
            add(GrindSlot(grindSlots.size + inv, server.mcPlayer.inventory.getItem(inv).toAgent(), true, inv))
        }
    }

    private class GrindSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
