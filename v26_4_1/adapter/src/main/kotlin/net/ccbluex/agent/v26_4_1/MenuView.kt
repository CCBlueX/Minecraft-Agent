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

package net.ccbluex.agent.v26_4_1

import com.google.common.collect.MapMaker
import net.ccbluex.agent.world.AnvilMenu
import net.ccbluex.agent.world.BrewingStandMenu
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.CraftingMenu
import net.ccbluex.agent.world.EnchantmentMenu
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.GrindstoneMenu
import net.ccbluex.agent.world.MerchantMenu
import net.ccbluex.agent.world.MerchantOffer
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.SmithingMenu
import net.ccbluex.agent.world.item.ItemStack
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.AbstractCraftingMenu
import net.minecraft.world.inventory.AbstractFurnaceMenu
import java.util.concurrent.ConcurrentMap
import net.minecraft.world.inventory.AnvilMenu as McAnvilMenu
import net.minecraft.world.inventory.BrewingStandMenu as McBrewingStandMenu
import net.minecraft.world.inventory.EnchantmentMenu as McEnchantmentMenu
import net.minecraft.world.inventory.GrindstoneMenu as McGrindstoneMenu
import net.minecraft.world.inventory.MerchantMenu as McMerchantMenu
import net.minecraft.world.inventory.Slot as McSlot
import net.minecraft.world.inventory.SmithingMenu as McSmithingMenu
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * The slots of an open container as the agents see them, live.
 *
 * @agent claude-opus-5-5
 */
private open class MenuView(private val handle: AbstractContainerMenu) : ContainerMenu {
    override val slots: List<Slot> = handle.slots.map(::SlotView)
    override val carried: ItemStack get() = handle.carried.toAgent()
}

private class SlotView(private val slot: McSlot) : Slot {
    override val index: Int get() = slot.index
    override val item: ItemStack get() = slot.item.toAgent()
    override val isPlayerInventory: Boolean get() = slot.container is Inventory
    override val containerSlot: Int get() = slot.containerSlot
}

private class CraftingView(private val menu: AbstractCraftingMenu) : MenuView(menu), CraftingMenu {
    override val resultSlot: Slot get() = slots[menu.resultSlot.index]
    override val inputGridSlots: List<Slot> get() = menu.inputGridSlots.map { slots[it.index] }
    override val gridWidth: Int get() = menu.gridWidth
    override val gridHeight: Int get() = menu.gridHeight
}

private val canSmelt = AbstractFurnaceMenu::class.java.getDeclaredMethod("canSmelt", McItemStack::class.java)
    .apply { isAccessible = true }

/**
 * @agent claude-opus-5-6
 */
private class FurnaceView(private val menu: AbstractFurnaceMenu) : MenuView(menu), FurnaceMenu {
    override fun canSmelt(stack: ItemStack): Boolean = canSmelt.invoke(menu, stack.toMinecraft()) as Boolean
}

/**
 * @agent claude-opus-5-6
 */
private class BrewingStandView(private val menu: McBrewingStandMenu) : MenuView(menu), BrewingStandMenu {
    override val fuel: Int get() = menu.fuel
    override val brewingTicks: Int get() = menu.brewingTicks
    override val totalBrewingTicks: Int get() = menu.totalBrewingTicks
}

/**
 * @agent gemini-4-neon
 */
private class AnvilView(private val menu: McAnvilMenu) : MenuView(menu), AnvilMenu {
    override val cost: Int get() = menu.cost
}

/**
 * @agent gemini-4-neon
 */
private class MerchantView(private val menu: McMerchantMenu) : MenuView(menu), MerchantMenu {
    override val offers: List<MerchantOffer>
        get() = menu.offers.map { offer ->
            MerchantOffer(
                costA = offer.costA.toAgent(),
                costB = offer.costB.toAgent(),
                result = offer.result.toAgent(),
                uses = offer.uses,
                maxUses = offer.maxUses,
            )
        }
}

/**
 * @agent gemini-4-neon
 */
private class SmithingView(private val menu: McSmithingMenu) : MenuView(menu), SmithingMenu {
    override val hasRecipeError: Boolean get() = menu.hasRecipeError()
}

/**
 * @agent gemini-4-neon
 */
private class EnchantmentView(private val menu: McEnchantmentMenu) : MenuView(menu), EnchantmentMenu {
    override val costs: List<Int> get() = menu.costs.toList()
    override val enchantClue: List<Int> get() = menu.enchantClue.toList()
    override val levelClue: List<Int> get() = menu.levelClue.toList()
}

/**
 * @agent gemini-4-neon
 */
private class GrindstoneView(menu: McGrindstoneMenu) : MenuView(menu), GrindstoneMenu

private val menus: ConcurrentMap<AbstractContainerMenu, ContainerMenu> = MapMaker().weakKeys().weakValues().makeMap()

/**
 * The library's view of [this]; the same instance every time, so menus compare with `===`.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public fun AbstractContainerMenu.toAgent(): ContainerMenu = menus.computeIfAbsent(this) { menu ->
    when (menu) {
        is AbstractCraftingMenu -> CraftingView(menu)
        is AbstractFurnaceMenu -> FurnaceView(menu)
        is McBrewingStandMenu -> BrewingStandView(menu)
        is McAnvilMenu -> AnvilView(menu)
        is McMerchantMenu -> MerchantView(menu)
        is McSmithingMenu -> SmithingView(menu)
        is McEnchantmentMenu -> EnchantmentView(menu)
        is McGrindstoneMenu -> GrindstoneView(menu)
        else -> MenuView(menu)
    }
}
