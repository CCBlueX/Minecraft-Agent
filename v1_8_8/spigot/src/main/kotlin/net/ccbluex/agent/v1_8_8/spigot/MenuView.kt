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

package net.ccbluex.agent.v1_8_8.spigot

import com.google.common.collect.MapMaker
import net.ccbluex.agent.world.AnvilMenu
import net.ccbluex.agent.world.BrewingStandMenu
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.CraftingMenu
import net.ccbluex.agent.world.EnchantmentMenu
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.MerchantMenu
import net.ccbluex.agent.world.MerchantOffer
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.item.ItemStack
import net.minecraft.server.v1_8_R3.Container
import net.minecraft.server.v1_8_R3.ContainerAnvil
import net.minecraft.server.v1_8_R3.ContainerBrewingStand
import net.minecraft.server.v1_8_R3.ContainerEnchantTable
import net.minecraft.server.v1_8_R3.ContainerFurnace
import net.minecraft.server.v1_8_R3.ContainerMerchant
import net.minecraft.server.v1_8_R3.ContainerWorkbench
import net.minecraft.server.v1_8_R3.IInventory
import net.minecraft.server.v1_8_R3.IMerchant
import net.minecraft.server.v1_8_R3.PlayerInventory
import net.minecraft.server.v1_8_R3.RecipesFurnace
import java.lang.reflect.Field
import java.util.concurrent.ConcurrentMap
import net.minecraft.server.v1_8_R3.Slot as McSlot

private open class MenuView(private val handle: Container, private val inventory: PlayerInventory) : ContainerMenu {
    override val slots: List<Slot> = handle.c.map(::SlotView)
    override val carried: ItemStack get() = StackView.of(inventory.carried)
}

private class SlotView(private val slot: McSlot) : Slot {
    override val index: Int get() = slot.rawSlotIndex
    override val item: ItemStack get() = StackView.of(slot.item)
    override val isPlayerInventory: Boolean get() = slot.inventory is PlayerInventory
    override val containerSlot: Int get() = slot.index
}

private class CraftingView(menu: ContainerWorkbench, inventory: PlayerInventory) :
    MenuView(menu, inventory), CraftingMenu {

    override val resultSlot: Slot get() = slots[0]
    override val inputGridSlots: List<Slot> get() = slots.subList(1, WORKBENCH_GRID_END)
    override val gridWidth: Int get() = WORKBENCH_GRID_SIZE
    override val gridHeight: Int get() = WORKBENCH_GRID_SIZE

    private companion object {
        const val WORKBENCH_GRID_SIZE = 3
        const val WORKBENCH_GRID_END = 1 + WORKBENCH_GRID_SIZE * WORKBENCH_GRID_SIZE
    }
}

/**
 * @agent claude-opus-5-6
 */
private class FurnaceView(menu: ContainerFurnace, inventory: PlayerInventory) :
    MenuView(menu, inventory), FurnaceMenu {
    override fun canSmelt(stack: ItemStack): Boolean =
        stack is StackView && RecipesFurnace.getInstance().getResult(stack.handle) != null
}

/**
 * 1.8 stands need no fuel; its server code brews every potion for 400 ticks.
 *
 * @agent claude-opus-5-6
 */
private class BrewingStandView(private val menu: ContainerBrewingStand, inventory: PlayerInventory) :
    MenuView(menu, inventory), BrewingStandMenu {
    override val fuel: Int? get() = null
    override val brewingTicks: Int get() = (STAND_FIELD.get(menu) as IInventory).getProperty(0)
    override val totalBrewingTicks: Int get() = 400

    private companion object {
        val STAND_FIELD: Field = ContainerBrewingStand::class.java.getDeclaredField("brewingStand").apply {
            isAccessible = true
        }
    }
}

/**
 * @agent gemini-4-neon
 */
private class AnvilView(private val menu: ContainerAnvil, inventory: PlayerInventory) :
    MenuView(menu, inventory), AnvilMenu {
    override val cost: Int get() = menu.a
}

/**
 * @agent gemini-4-neon
 */
private class MerchantView(private val menu: ContainerMerchant, private val inventory: PlayerInventory) :
    MenuView(menu, inventory), MerchantMenu {
    override val offers: List<MerchantOffer>
        get() {
            val trader = MERCHANT_FIELD.get(menu) as? IMerchant ?: return emptyList()
            val list = trader.getOffers(inventory.player) ?: return emptyList()
            return buildList(list.size) {
                for (recipe in list) {
                    add(
                        MerchantOffer(
                            costA = StackView.of(recipe.buyItem1),
                            costB = if (recipe.hasSecondItem()) StackView.of(recipe.buyItem2) else ItemStack.EMPTY,
                            result = StackView.of(recipe.buyItem3),
                            uses = recipe.e(),
                            maxUses = recipe.f(),
                        ),
                    )
                }
            }
        }

    private companion object {
        val MERCHANT_FIELD: Field = ContainerMerchant::class.java.getDeclaredField("merchant").apply {
            isAccessible = true
        }
    }
}

/**
 * @agent gemini-4-neon
 */
private class EnchantmentView(private val menu: ContainerEnchantTable, inventory: PlayerInventory) :
    MenuView(menu, inventory), EnchantmentMenu {
    override val costs: List<Int> get() = menu.costs.toList()
    override val enchantClue: List<Int> get() = menu.h.map { if (it < 0) -1 else it and BYTE_MASK }
    override val levelClue: List<Int> get() = menu.h.map { if (it < 0) -1 else (it ushr LEVEL_SHIFT) and BYTE_MASK }

    private companion object {
        const val BYTE_MASK = 0xFF
        const val LEVEL_SHIFT = 8
    }
}

private val menus: ConcurrentMap<Container, ContainerMenu> = MapMaker().weakKeys().weakValues().makeMap()

/**
 * The library's view of this 1.8 container, cached per container instance so menus compare by identity.
 *
 * @agent gemini-4-neon
 */
internal fun Container.toAgent(inventory: PlayerInventory): ContainerMenu = menus.computeIfAbsent(this) { menu ->
    when (menu) {
        is ContainerWorkbench -> CraftingView(menu, inventory)
        is ContainerFurnace -> FurnaceView(menu, inventory)
        is ContainerBrewingStand -> BrewingStandView(menu, inventory)
        is ContainerAnvil -> AnvilView(menu, inventory)
        is ContainerMerchant -> MerchantView(menu, inventory)
        is ContainerEnchantTable -> EnchantmentView(menu, inventory)
        else -> MenuView(menu, inventory)
    }
}
