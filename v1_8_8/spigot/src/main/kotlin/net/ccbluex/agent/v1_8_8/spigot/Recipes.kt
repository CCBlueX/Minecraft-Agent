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

import net.ccbluex.agent.world.item.GridRecipe
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Recipes
import net.ccbluex.agent.world.item.SmeltingRecipe
import net.minecraft.server.v1_8_R3.CraftingManager
import net.minecraft.server.v1_8_R3.ItemBlock
import net.minecraft.server.v1_8_R3.RecipesFurnace
import net.minecraft.server.v1_8_R3.TileEntityFurnace
import org.bukkit.Bukkit
import org.bukkit.craftbukkit.v1_8_R3.inventory.CraftItemStack
import org.bukkit.inventory.FurnaceRecipe
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.Recipe
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.inventory.ShapelessRecipe
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack

/**
 * The recipes read last and what the server had then, as plugins change its lists in place.
 */
private var known: Pair<List<Any?>, Recipes>? = null

/**
 * What the server crafts and smelts; what the game makes by its own code, as dyed armor, is left out, and so are items
 * with a name, lore or enchantments of their own and what takes one variant of an item only.
 *
 * @agent claude-opus-5-6
 */
internal fun serverRecipes(): Recipes {
    val furnace = RecipesFurnace.getInstance()
    val source = CraftingManager.getInstance().recipes + furnace.customRecipes.keys + furnace.recipes.keys
    known?.let { (at, recipes) -> if (at == source) return recipes }
    val all = Bukkit.recipeIterator().asSequence().filterNotNull().filter { !it.result.hasItemMeta() }.toList()
    val ticks = TileEntityFurnace().a(null as McItemStack?)
    val smelting = all.filterIsInstance<FurnaceRecipe>()
        .map { SmeltingRecipe(setOf(it.input.agentItem), it.result.agentItem, it.result.amount, ticks) }
    return Recipes(crafting(all), smelting).also { known = source to it }
}

/**
 * The recipes of the grid that work with every variant of what they take, as an item here stands for all of them: not
 * the fence made of the planks of one tree, but planks, which any log makes.
 *
 * @agent claude-opus-5-6
 */
private fun crafting(recipes: List<Recipe>): List<GridRecipe> = recipes.groupBy(::gridRecipe)
    .filterValues { same ->
        same.flatMap { it.ingredients }.filterNotNull().groupBy { it.agentItem }.values.all { stacks ->
            stacks.flatMapTo(HashSet()) { it.variants(it.durability) } == stacks[0].variants(Short.MAX_VALUE)
        }
    }
    .keys.filterNotNull()

/**
 * @agent claude-opus-5-6
 */
private fun gridRecipe(recipe: Recipe): GridRecipe? {
    val result = recipe.result
    val cells = recipe.ingredients.map { stack -> stack?.let { setOf(it.agentItem) } }
    return when (recipe) {
        is ShapedRecipe -> GridRecipe(result.agentItem, result.amount, recipe.shape[0].length, cells)
        is ShapelessRecipe -> GridRecipe.shapeless(result.agentItem, result.amount, cells.filterNotNull())
        else -> null
    }
}

private val Recipe.ingredients: List<ItemStack?>
    get() = when (this) {
        is ShapedRecipe -> ingredientMap.let { taken -> shape.flatMap { row -> row.map(taken::get) } }
        is ShapelessRecipe -> ingredientList
        else -> emptyList()
    }

/**
 * The names of what an ingredient with this [data] takes, where the largest one takes any.
 *
 * @agent claude-opus-5-6
 */
private fun ItemStack.variants(data: Short): Set<String> {
    val item = CraftItemStack.asNMSCopy(this)?.item ?: return emptySet()
    val block = (item as? ItemBlock)?.d()
    val taken: Iterable<Int> = when {
        data != Short.MAX_VALUE -> data..data
        block != null -> block.P().a().map(block::getDropData)
        else -> 0..15
    }
    return taken.mapTo(HashSet()) { item.e_(McItemStack(item, 1, it)) }
}

private val ItemStack.agentItem: Item get() = StackView.of(CraftItemStack.asNMSCopy(this)).item
