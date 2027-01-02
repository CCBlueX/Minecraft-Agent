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

package net.ccbluex.agent.v1_8_8.spigot.smoke

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.craft.nextStep
import net.ccbluex.agent.world.item.Item
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.ShapelessRecipe

/**
 * The steps [body] plans otherwise than the recipes and fuels of the server lead to, the last with one a plugin added.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal fun wrongSteps(body: BotBody): List<String> {
    val inventory = body.entity.inventory
    fun next(item: String, vararg carried: ItemStack): String {
        inventory.clear()
        inventory.addItem(*carried)
        val stacks = (0 until inventory.size).map(body.player.inventory::getItem)
        return when (val step = nextStep(setOf(Item.of(item)), 1, body.recipes, stacks, false, false)) {
            is Step.Gather -> "gather ${step.resource}"
            is Step.Craft -> "craft ${step.times} ${step.recipe.result}"
            is Step.Smelt -> "smelt ${step.count} ${step.input.single()} with ${step.fuels}"
            else -> "$step"
        }
    }

    val ore = ItemStack(Material.IRON_ORE, 3)
    val stations = arrayOf(ItemStack(Material.WORKBENCH), ItemStack(Material.FURNACE))
    val steps = mutableListOf(
        next("wooden_pickaxe") to "gather LOGS",
        next("wooden_pickaxe", ItemStack(Material.LOG_2, 3)) to "craft 1 minecraft:oak_planks",
        next("iron_ingot", ItemStack(Material.STONE_PICKAXE), *stations, ItemStack(Material.COAL)) to "gather IRON",
        next("iron_ingot", ore, *stations) to "gather LOGS",
        next("iron_ingot", ore, *stations, ItemStack(Material.WOOD)) to
            "smelt 1 minecraft:iron_ore with [minecraft:oak_planks]",
        next("sponge", ItemStack(Material.DIRT)) to "${Step.Stuck("no way to get sponge")}",
        next("oak_fence", *stations, ItemStack(Material.WOOD, 8, 2)) to "${Step.Stuck("no way to get oak_fence")}",
        next("oak_door", *stations, ItemStack(Material.WOOD, 8, 1)) to "${Step.Stuck("no way to get oak_door")}",
        next("coal_block", *stations, ItemStack(Material.COAL, 9, 1)) to "${Step.Stuck("no way to get coal_block")}",
        next("torch", ItemStack(Material.STICK), ItemStack(Material.COAL, 1, 1)) to "craft 1 minecraft:torch",
        next("chest", *stations, ItemStack(Material.WOOD, 8, 2)) to "craft 1 minecraft:chest",
    )
    Bukkit.addRecipe(ShapelessRecipe(ItemStack(Material.SPONGE)).addIngredient(Material.DIRT, -1))
    steps += next("sponge", ItemStack(Material.DIRT)) to "craft 1 minecraft:sponge"
    inventory.clear()
    return steps.filter { (planned, right) -> planned != right }.map { (planned, right) -> "$planned, not $right" }
}
