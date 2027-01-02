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

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.world.item.GridRecipe
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Recipes
import net.ccbluex.agent.world.item.SmeltingRecipe
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.RecipePropertySet
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay
import net.minecraft.world.item.crafting.display.RecipeDisplay
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay
import net.minecraft.world.item.crafting.display.SlotDisplay

/**
 * The crafting and furnace recipes among these, with the items the tags hold now; what the game makes by its own code,
 * as dyed armor, is left out, and so are items with components of their own.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun Iterable<RecipeDisplay>.toAgent(): Recipes = Recipes(mapNotNull(::crafting), mapNotNull(::smelting))

/**
 * These recipes without what the furnaces of the server do not take, which sends their [inputs]; all of them while it
 * sent none.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun Recipes.smeltingOnly(inputs: RecipePropertySet): Recipes {
    if (inputs === RecipePropertySet.EMPTY) return this
    val smelting = smelting.map { recipe ->
        recipe.copy(input = recipe.input.filterTo(LinkedHashSet()) { inputs.test(ItemStack(it.toMinecraft())) })
    }
    return Recipes(crafting, smelting.filter { it.input.isNotEmpty() })
}

/**
 * @agent claude-opus-5-6
 */
private fun crafting(display: RecipeDisplay): GridRecipe? {
    val (result, count) = display.result().stack() ?: return null
    return when (display) {
        is ShapedCraftingRecipeDisplay -> GridRecipe(
            result, count, display.width, display.ingredients.map { if (it is SlotDisplay.Empty) null else it.items() },
        )
        is ShapelessCraftingRecipeDisplay -> GridRecipe.shapeless(result, count, display.ingredients.map { it.items() })
        else -> null
    }
}

/**
 * @agent claude-opus-5-6
 */
private fun smelting(display: RecipeDisplay): SmeltingRecipe? {
    val (result, count) = display.result().stack() ?: return null
    if (display !is FurnaceRecipeDisplay || Items.FURNACE.toAgent() !in display.craftingStation.items()) return null
    return SmeltingRecipe(display.ingredient.items(), result, count, display.duration).takeIf { it.input.isNotEmpty() }
}

/**
 * @agent claude-opus-5-6
 */
private fun SlotDisplay.stack(): Pair<Item, Int>? = when (this) {
    is SlotDisplay.ItemSlotDisplay -> item.value().toAgent() to 1
    is SlotDisplay.ItemStackSlotDisplay ->
        if (stack.components.isEmpty) stack.item.value().toAgent() to stack.count else null
    else -> null
}

/**
 * @agent claude-opus-5-6
 */
private fun SlotDisplay.items(): Set<Item> = when (this) {
    is SlotDisplay.TagSlotDisplay -> {
        val items = tag.unwrapKey().map(BuiltInRegistries.ITEM::getTagOrEmpty).orElse(tag)
        items.mapTo(LinkedHashSet()) { it.value().toAgent() }
    }
    is SlotDisplay.WithRemainder -> input.items()
    is SlotDisplay.Composite -> contents.flatMapTo(LinkedHashSet()) { it.items() }
    else -> setOfNotNull(stack()?.first)
}
