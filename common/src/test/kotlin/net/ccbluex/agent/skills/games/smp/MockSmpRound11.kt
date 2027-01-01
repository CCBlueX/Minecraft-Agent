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
import net.ccbluex.agent.world.EnchantmentMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.SmithingMenu
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemStack
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments

/**
 * Round 11 mock-server extensions: Smithing Table diamond-to-Netherite upgrades ([SmithingMenu]) and Enchanting Table
 * lapis bootstrapping ([EnchantmentMenu] + `clickMenuButton`).
 *
 * @agent gemini-4-neon
 */
internal class MockSmpRound11(private val server: MockSmpServer) {

    var smithingOpsCompleted: Int = 0
    var tableEnchantsCompleted: Int = 0
    var enchantTopRowCost: Int = 30

    private val smithingSlots = Array(4) { McItemStack.EMPTY }
    private var smithingCarried: McItemStack = McItemStack.EMPTY
    private var smithingError: Boolean = false

    private val enchantSlots = Array(2) { McItemStack.EMPTY }
    private var enchantCarried: McItemStack = McItemStack.EMPTY
    private val enchantCosts = intArrayOf(0, 0, 0)
    private val enchantClues = intArrayOf(-1, -1, -1)
    private val levelClues = intArrayOf(-1, -1, -1)

    fun openSmithing(): SmithingMenu {
        smithingSlots.fill(McItemStack.EMPTY)
        smithingCarried = McItemStack.EMPTY
        smithingError = false
        return object : SmithingMenu {
            override val hasRecipeError: Boolean get() = smithingError
            override val carried: ItemStack get() = smithingCarried.toAgent()
            override val slots: List<Slot> get() = buildMenuSlots(smithingSlots)
        }
    }

    fun handleSmithingClick(slotIndex: Int, type: ContainerInput) {
        if (slotIndex < 0) {
            smithingCarried = McItemStack.EMPTY
            return
        }
        if (slotIndex == SmithingMenu.RESULT_SLOT) {
            completeSmithingOp()
            return
        }
        if (type == ContainerInput.QUICK_MOVE) {
            if (slotIndex in 0..2 && !smithingSlots[slotIndex].isEmpty) {
                server.mcPlayer.inventory.add(smithingSlots[slotIndex].copy())
                smithingSlots[slotIndex] = McItemStack.EMPTY
            }
            recomputeSmithing()
            return
        }
        pickupSwap(smithingSlots, slotIndex, 4, ::smithingCarried) { smithingCarried = it }
        recomputeSmithing()
    }

    fun closeSmithing() {
        for (i in 0..2) {
            if (!smithingSlots[i].isEmpty) {
                server.mcPlayer.inventory.add(smithingSlots[i].copy())
                smithingSlots[i] = McItemStack.EMPTY
            }
        }
        smithingSlots[3] = McItemStack.EMPTY
        if (!smithingCarried.isEmpty) {
            server.mcPlayer.inventory.add(smithingCarried.copy())
            smithingCarried = McItemStack.EMPTY
        }
        smithingError = false
    }

    fun openEnchanting(): EnchantmentMenu {
        enchantSlots.fill(McItemStack.EMPTY)
        enchantCarried = McItemStack.EMPTY
        clearEnchantOffers()
        return object : EnchantmentMenu {
            override val costs: List<Int> get() = enchantCosts.toList()
            override val enchantClue: List<Int> get() = enchantClues.toList()
            override val levelClue: List<Int> get() = levelClues.toList()
            override val carried: ItemStack get() = enchantCarried.toAgent()
            override val slots: List<Slot> get() = buildMenuSlots(enchantSlots)
        }
    }

    fun handleEnchantingClick(slotIndex: Int, type: ContainerInput) {
        if (slotIndex < 0) {
            enchantCarried = McItemStack.EMPTY
            return
        }
        if (type == ContainerInput.QUICK_MOVE) {
            if (slotIndex in 0..1 && !enchantSlots[slotIndex].isEmpty) {
                server.mcPlayer.inventory.add(enchantSlots[slotIndex].copy())
                enchantSlots[slotIndex] = McItemStack.EMPTY
            }
            recomputeEnchantOffers()
            return
        }
        pickupSwap(enchantSlots, slotIndex, 2, ::enchantCarried) { enchantCarried = it }
        recomputeEnchantOffers()
    }

    fun handleEnchantButton(buttonId: Int) {
        if (buttonId !in 0..2) return
        val cost = enchantCosts[buttonId]
        val gear = enchantSlots[EnchantmentMenu.ITEM_SLOT]
        val lapis = enchantSlots[EnchantmentMenu.LAPIS_SLOT]
        val requiredLapis = buttonId + 1
        if (cost <= 0 || gear.isEmpty) return
        if (!server.mcPlayer.isCreative) {
            if (server.mcPlayer.experienceLevel < cost) return
            if (lapis.isEmpty || lapis.item.toAgent() != EnchantingLoop.LAPIS_LAZULI || lapis.count < requiredLapis) {
                return
            }
            server.mcPlayer.experienceLevel = (server.mcPlayer.experienceLevel - requiredLapis).coerceAtLeast(0)
            lapis.shrink(requiredLapis)
            if (lapis.isEmpty) enchantSlots[EnchantmentMenu.LAPIS_SLOT] = McItemStack.EMPTY
        }
        val tier = (buttonId + 2).coerceAtMost(4)
        applyTableEnchants(gear, tier)
        clearEnchantOffers()
        tableEnchantsCompleted++
    }

    fun closeEnchanting() {
        for (i in 0..1) {
            if (!enchantSlots[i].isEmpty) {
                server.mcPlayer.inventory.add(enchantSlots[i].copy())
                enchantSlots[i] = McItemStack.EMPTY
            }
        }
        if (!enchantCarried.isEmpty) {
            server.mcPlayer.inventory.add(enchantCarried.copy())
            enchantCarried = McItemStack.EMPTY
        }
        clearEnchantOffers()
    }

    private fun recomputeSmithing() {
        val tpl = smithingSlots[SmithingMenu.TEMPLATE_SLOT]
        val base = smithingSlots[SmithingMenu.BASE_SLOT]
        val add = smithingSlots[SmithingMenu.ADDITIONAL_SLOT]
        smithingSlots[SmithingMenu.RESULT_SLOT] = McItemStack.EMPTY
        smithingError = false
        if (tpl.isEmpty || base.isEmpty || add.isEmpty) return
        val validTpl = tpl.item.toAgent() == SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE
        val validAdd = add.item.toAgent() == SmithingUpgrade.NETHERITE_INGOT
        val nextItem = SmithingUpgrade.DIAMOND_TO_NETHERITE[base.item.toAgent()]
        if (!validTpl || !validAdd || nextItem == null) {
            smithingError = true
            return
        }
        val upgraded = McItemStack(nextItem.toMinecraft(), 1)
        val enchants = base.get(DataComponents.ENCHANTMENTS)
        if (enchants != null && !enchants.isEmpty) upgraded.set(DataComponents.ENCHANTMENTS, enchants)
        if (base.damageValue > 0) upgraded.damageValue = base.damageValue
        smithingSlots[SmithingMenu.RESULT_SLOT] = upgraded
    }

    private fun completeSmithingOp() {
        val result = smithingSlots[SmithingMenu.RESULT_SLOT]
        if (result.isEmpty || smithingError) return
        server.mcPlayer.inventory.add(result.copy())
        smithingSlots[SmithingMenu.TEMPLATE_SLOT].shrink(1)
        if (smithingSlots[SmithingMenu.TEMPLATE_SLOT].isEmpty) {
            smithingSlots[SmithingMenu.TEMPLATE_SLOT] = McItemStack.EMPTY
        }
        smithingSlots[SmithingMenu.BASE_SLOT] = McItemStack.EMPTY
        smithingSlots[SmithingMenu.ADDITIONAL_SLOT].shrink(1)
        if (smithingSlots[SmithingMenu.ADDITIONAL_SLOT].isEmpty) {
            smithingSlots[SmithingMenu.ADDITIONAL_SLOT] = McItemStack.EMPTY
        }
        smithingSlots[SmithingMenu.RESULT_SLOT] = McItemStack.EMPTY
        smithingOpsCompleted++
        recomputeSmithing()
    }

    private fun recomputeEnchantOffers() {
        val gear = enchantSlots[EnchantmentMenu.ITEM_SLOT]
        if (gear.isEmpty || !EnchantingLoop.isEnchantableGear(gear.toAgent())) {
            clearEnchantOffers()
            return
        }
        enchantCosts[0] = (enchantTopRowCost / 4).coerceAtLeast(1)
        enchantCosts[1] = (enchantTopRowCost / 2).coerceAtLeast(2)
        enchantCosts[2] = enchantTopRowCost.coerceAtLeast(3)
        enchantClues[0] = 0
        enchantClues[1] = 0
        enchantClues[2] = 0
        levelClues[0] = 1
        levelClues[1] = 2
        levelClues[2] = 4
    }

    private fun applyTableEnchants(gear: McItemStack, tier: Int) {
        val lookup = server.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        val id = gear.item.toAgent().id
        val primary = when {
            id.endsWith("_sword") -> McEnchantments.SHARPNESS
            id.endsWith("_pickaxe") || id.endsWith("_axe") -> McEnchantments.EFFICIENCY
            else -> McEnchantments.PROTECTION
        }
        gear.enchant(lookup.getOrThrow(primary), tier)
        if (tier >= 3) gear.enchant(lookup.getOrThrow(McEnchantments.UNBREAKING), 3)
    }

    private fun clearEnchantOffers() {
        enchantCosts.fill(0)
        enchantClues.fill(-1)
        levelClues.fill(-1)
    }

    private fun buildMenuSlots(top: Array<McItemStack>): List<Slot> = buildList {
        for (i in top.indices) add(StationSlot(i, top[i].toAgent(), false, i))
        for (inv in 0 until Inventory.INVENTORY_SIZE) {
            add(StationSlot(top.size + inv, server.mcPlayer.inventory.getItem(inv).toAgent(), true, inv))
        }
    }

    private fun pickupSwap(
        top: Array<McItemStack>,
        slotIndex: Int,
        topSize: Int,
        getCarried: () -> McItemStack,
        setCarried: (McItemStack) -> Unit,
    ) {
        val carried = getCarried()
        val inTop = slotIndex in 0 until topSize
        val invSlot = slotIndex - topSize
        if (!inTop && invSlot !in 0 until Inventory.INVENTORY_SIZE) return
        val current = if (inTop) top[slotIndex] else server.mcPlayer.inventory.getItem(invSlot)
        val nextSlot = if (carried.isEmpty) McItemStack.EMPTY else carried.copy()
        val nextCarried = if (carried.isEmpty || !current.isEmpty) current.copy() else McItemStack.EMPTY
        if (inTop) top[slotIndex] = nextSlot else server.mcPlayer.inventory.setItem(invSlot, nextSlot)
        setCarried(nextCarried)
    }

    private class StationSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
