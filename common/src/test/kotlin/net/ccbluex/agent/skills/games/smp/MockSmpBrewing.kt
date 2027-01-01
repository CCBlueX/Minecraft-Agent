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
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.alchemy.Potion
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Simulated 5-slot brewing-stand menu backing [MockSmpMenus] for autonomous multi-stage potion brewing benchmarks.
 * Matches vanilla Minecraft fuel consumption (1 blaze powder -> 20 charges) and reagent transforms (nether wart,
 * magma cream, blaze powder, sugar, redstone, glowstone dust, gunpowder splash).
 *
 * @agent gemini-4-neon
 */
internal class MockSmpBrewing(private val server: MockSmpServer) {

    private val slots = Array(5) { McItemStack.EMPTY }
    private var carried: McItemStack = McItemStack.EMPTY
    private var fuelCharges: Int = 0
    private var progress: Int = 0
    var brewTimeTicks: Int = 4

    private val isLegacy: Boolean get() = server.world.mechanics == Mechanics.V1_8
    private val standSlotCount: Int get() = if (isLegacy) 4 else 5

    fun open(): ContainerMenu {
        progress = 0
        return object : ContainerMenu {
            override val slots: List<Slot>
                get() = buildList {
                    val count = standSlotCount
                    for (i in 0 until count) {
                        add(BrewSlot(i, this@MockSmpBrewing.slots[i].toAgent(), false, i))
                    }
                    for (inv in 0 until Inventory.INVENTORY_SIZE) {
                        add(
                            BrewSlot(
                                count + inv,
                                server.mcPlayer.inventory.getItem(inv).toAgent(),
                                true,
                                inv,
                            ),
                        )
                    }
                }
            override val carried: ItemStack get() = this@MockSmpBrewing.carried.toAgent()
        }
    }

    fun tick() {
        val legacy = isLegacy
        if (!legacy) {
            val fuel = slots[4]
            if (fuelCharges <= 0 && !fuel.isEmpty && fuel.item.toAgent() == KitCrafting.BLAZE_POWDER) {
                fuel.shrink(1)
                fuelCharges = 20
            }
        }
        val reagent = slots[3]
        if ((!legacy && fuelCharges <= 0) || reagent.isEmpty || !canBrewAny(reagent.item.toAgent())) {
            progress = 0
            return
        }
        progress++
        if (progress < brewTimeTicks) return
        progress = 0
        val reagentItem = reagent.item.toAgent()
        for (i in 0..2) {
            val next = transform(slots[i], reagentItem)
            if (next != null) slots[i] = next
        }
        reagent.shrink(1)
        if (!legacy) fuelCharges = (fuelCharges - 1).coerceAtLeast(0)
    }

    fun handleClick(slotIndex: Int, button: Int, type: ContainerInput) {
        if (slotIndex < 0) {
            carried = McItemStack.EMPTY
            return
        }
        if (type == ContainerInput.QUICK_MOVE) {
            quickMove(slotIndex)
            return
        }
        if (slotIndex in 0 until standSlotCount) {
            clickStandSlot(slotIndex, button)
            return
        }
        clickPlayerSlot(slotIndex - standSlotCount)
    }

    private fun quickMove(slotIndex: Int) {
        val count = standSlotCount
        if (slotIndex in 0 until count && !slots[slotIndex].isEmpty) {
            server.mcPlayer.inventory.add(slots[slotIndex].copy())
            slots[slotIndex] = McItemStack.EMPTY
            return
        }
        val invSlot = slotIndex - count
        if (invSlot !in 0 until Inventory.INVENTORY_SIZE) return
        val stack = server.mcPlayer.inventory.getItem(invSlot)
        val emptyBottle = (0..2).firstOrNull { slots[it].isEmpty } ?: return
        if (!stack.isEmpty && stack.item.toAgent() == SmpBrewing.POTION_ITEM) {
            slots[emptyBottle] = stack.copyWithCount(1)
            stack.shrink(1)
        }
    }

    private fun clickPlayerSlot(invSlot: Int) {
        if (invSlot !in 0 until Inventory.INVENTORY_SIZE) return
        val prev = server.mcPlayer.inventory.getItem(invSlot)
        if (carried.isEmpty) {
            carried = prev.copy()
            server.mcPlayer.inventory.setItem(invSlot, McItemStack.EMPTY)
        } else if (prev.isEmpty) {
            server.mcPlayer.inventory.setItem(invSlot, carried.copy())
            carried = McItemStack.EMPTY
        } else if (McItemStack.isSameItemSameComponents(prev, carried)) {
            prev.grow(carried.count)
            carried = McItemStack.EMPTY
        } else {
            server.mcPlayer.inventory.setItem(invSlot, carried.copy())
            carried = prev.copy()
        }
    }

    fun close() {
        if (!carried.isEmpty) {
            server.mcPlayer.inventory.add(carried.copy())
            carried = McItemStack.EMPTY
        }
    }

    private fun clickStandSlot(slotIndex: Int, button: Int) {
        val current = slots[slotIndex]
        if (carried.isEmpty) {
            carried = current.copy()
            slots[slotIndex] = McItemStack.EMPTY
            return
        }
        if (button == 1) {
            if (current.isEmpty) {
                slots[slotIndex] = carried.copyWithCount(1)
                carried.shrink(1)
            } else if (McItemStack.isSameItemSameComponents(current, carried)) {
                current.grow(1)
                carried.shrink(1)
            }
            return
        }
        slots[slotIndex] = carried.copy()
        carried = current.copy()
    }

    private fun canBrewAny(reagent: Item): Boolean = (0..2).any { transform(slots[it], reagent) != null }

    private fun transform(bottle: McItemStack, reagent: Item): McItemStack? {
        if (bottle.isEmpty) return null
        val contents = bottle.get(DataComponents.POTION_CONTENTS) ?: return null
        val potion = contents.potion().orElse(null) ?: return null
        val isSplash = bottle.item.toAgent() == Items.SPLASH_POTION
        if (reagent == KitCrafting.GUNPOWDER && !isSplash && potion != Potions.WATER && potion != Potions.AWKWARD) {
            return PotionContents.createItemStack(Items.SPLASH_POTION.toMinecraft(), potion)
        }
        val next: Holder<Potion> = nextPotion(potion, reagent) ?: return null
        val item = if (isSplash) Items.SPLASH_POTION else SmpBrewing.POTION_ITEM
        return PotionContents.createItemStack(item.toMinecraft(), next)
    }

    private fun nextPotion(current: Holder<Potion>, reagent: Item): Holder<Potion>? = when {
        current == Potions.WATER && reagent == Items.NETHER_WART -> Potions.AWKWARD
        current == Potions.AWKWARD && reagent == SmpBrewing.MAGMA_CREAM -> Potions.FIRE_RESISTANCE
        current == Potions.AWKWARD && reagent == KitCrafting.BLAZE_POWDER -> Potions.STRENGTH
        current == Potions.AWKWARD && reagent == SmpBrewing.SUGAR -> Potions.SWIFTNESS
        current == Potions.FIRE_RESISTANCE && reagent == SmpBrewing.REDSTONE -> Potions.LONG_FIRE_RESISTANCE
        current == Potions.STRENGTH && reagent == SmpBrewing.GLOWSTONE_DUST -> Potions.STRONG_STRENGTH
        current == Potions.STRENGTH && reagent == SmpBrewing.REDSTONE -> Potions.LONG_STRENGTH
        current == Potions.SWIFTNESS && reagent == SmpBrewing.GLOWSTONE_DUST -> Potions.STRONG_SWIFTNESS
        current == Potions.SWIFTNESS && reagent == SmpBrewing.REDSTONE -> Potions.LONG_SWIFTNESS
        else -> null
    }

    private class BrewSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
