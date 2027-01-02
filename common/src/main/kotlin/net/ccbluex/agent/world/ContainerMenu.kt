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

package net.ccbluex.agent.world

import net.ccbluex.agent.world.item.ItemStack

/**
 * An open container's slots, as the server numbers them.
 *
 * @agent claude-opus-5-5
 */
public interface ContainerMenu {
    public val slots: List<Slot>

    /**
     * What the cursor holds.
     */
    public val carried: ItemStack

    public companion object {
        /**
         * The slot index of a click outside the menu, which drops what the cursor holds.
         */
        public const val SLOT_CLICKED_OUTSIDE: Int = -999
    }
}

/**
 * A crafting grid: the own inventory's 2 by 2 or a crafting table's 3 by 3, with the slot of the result.
 *
 * @agent claude-sonnet-5-5
 */
public interface CraftingMenu : ContainerMenu {
    public val resultSlot: Slot
    public val inputGridSlots: List<Slot>
    public val gridWidth: Int
    public val gridHeight: Int
}

/**
 * A furnace, blast furnace or smoker, with the input, fuel and result slots at 0, 1 and 2.
 *
 * @agent claude-sonnet-5-5
 */
public interface FurnaceMenu : ContainerMenu {
    /**
     * Whether this kind of furnace has a recipe for [stack]; true where an adapter does not tell.
     *
     * @agent claude-opus-5-6
     */
    public fun canSmelt(stack: ItemStack): Boolean = true
}

/**
 * A brewing stand, with the bottles at 0, 1 and 2, the reagent at [REAGENT_SLOT] and the fuel at [FUEL_SLOT], which
 * 1.8 does not have.
 *
 * @agent claude-opus-5-6
 */
public interface BrewingStandMenu : ContainerMenu {
    /**
     * How many more brews its fuel lasts; null where a stand needs none.
     */
    public val fuel: Int?

    /**
     * How many ticks the brew under way still takes; 0 when nothing brews.
     */
    public val brewingTicks: Int

    /**
     * How many ticks a brew takes.
     */
    public val totalBrewingTicks: Int

    public companion object {
        public const val REAGENT_SLOT: Int = 3
        public const val FUEL_SLOT: Int = 4
    }
}

/**
 * An anvil, with target input, sacrifice/book input and combined result at slots 0, 1 and 2.
 *
 * @agent gemini-4-neon
 */
public interface AnvilMenu : ContainerMenu {
    /**
     * Experience level cost to take the result stack, or 0 when no valid output is ready.
     */
    public val cost: Int
}

/**
 * A smithing table, with template, base gear, addition ingot/material and upgraded result at slots 0, 1, 2 and 3.
 *
 * @agent gemini-4-neon
 */
public interface SmithingMenu : ContainerMenu {
    /**
     * Whether the current input combination produces a recipe error.
     */
    public val hasRecipeError: Boolean get() = false

    public companion object {
        public const val TEMPLATE_SLOT: Int = 0
        public const val BASE_SLOT: Int = 1
        public const val ADDITIONAL_SLOT: Int = 2
        public const val RESULT_SLOT: Int = 3
    }
}

/**
 * An enchanting table, with target item at slot 0, lapis lazuli at slot 1, and three selectable enchanting rows
 * (`buttonId` 0..2).
 *
 * @agent gemini-4-neon
 */
public interface EnchantmentMenu : ContainerMenu {
    /**
     * Required experience level threshold for each of the 3 enchanting rows (0 when unavailable).
     */
    public val costs: List<Int>

    /**
     * Preview enchantment registry id clue for each of the 3 rows (-1 when hidden or unavailable).
     */
    public val enchantClue: List<Int>

    /**
     * Preview enchantment level clue for each of the 3 rows (-1 when hidden or unavailable).
     */
    public val levelClue: List<Int>

    public companion object {
        public const val ITEM_SLOT: Int = 0
        public const val LAPIS_SLOT: Int = 1
    }
}

/**
 * A grindstone, with two repair/disenchant input slots at 0 and 1 and the disenchanted output at slot 2.
 *
 * @agent gemini-4-neon
 */
public interface GrindstoneMenu : ContainerMenu {
    public companion object {
        public const val INPUT_SLOT: Int = 0
        public const val ADDITIONAL_SLOT: Int = 1
        public const val RESULT_SLOT: Int = 2
    }
}

/**
 * One villager or wandering-trader offer exposed by a [MerchantMenu].
 *
 * @agent gemini-4-neon
 */
public data class MerchantOffer @JvmOverloads constructor(
    public val costA: ItemStack,
    public val costB: ItemStack = ItemStack.EMPTY,
    public val result: ItemStack,
    public val uses: Int = 0,
    public val maxUses: Int = 12,
) {
    /**
     * Whether this offer has reached [maxUses] and cannot be traded again until the villager restocks.
     */
    public val isOutOfStock: Boolean
        get() = uses >= maxUses
}

/**
 * A villager or wandering-trader trade screen, with payment slots at 0 and 1 and the trade result at slot 2.
 *
 * @agent gemini-4-neon
 */
public interface MerchantMenu : ContainerMenu {
    /**
     * All offers currently advertised by the merchant, in selection-index order.
     */
    public val offers: List<MerchantOffer>
}

/**
 * A slot of a [ContainerMenu]: [index] in the menu, [isPlayerInventory] for the player's own slots below the
 * container's.
 *
 * @agent claude-opus-5-5
 */
public interface Slot {
    public val index: Int
    public val item: ItemStack
    public val isPlayerInventory: Boolean

    /**
     * The index in the container the slot belongs to, such as 0 to 35 for the main inventory.
     */
    public val containerSlot: Int
}

/**
 * The click kinds of a container.
 *
 * @agent claude-opus-5-5
 */
public enum class ContainerInput { PICKUP, QUICK_MOVE, SWAP, CLONE, THROW, QUICK_CRAFT, PICKUP_ALL }
