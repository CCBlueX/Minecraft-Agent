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

package net.ccbluex.agent.v26_4_1.paper

import net.ccbluex.agent.v26_4_1.burnTicks
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.Recipes
import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.crafting.RecipeManager
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.FurnaceBlockEntity

/**
 * The recipes read last, with the item properties the server makes anew for every change of its recipes.
 */
private var known: Pair<Any, Recipes>? = null

/**
 * @agent claude-opus-5-6
 */
internal fun RecipeManager.toAgent(): Recipes {
    val properties = synchronizedItemProperties
    known?.let { (at, recipes) -> if (at === properties) return recipes }
    return getRecipes().flatMap { it.value().display() }.toAgent().also { known = properties to it }
}

/**
 * A furnace of [server] that stands nowhere, to ask how much it smelts with a stack.
 *
 * @agent claude-opus-5-6
 */
internal class Furnace(private val server: MinecraftServer) :
    FurnaceBlockEntity(BlockPos.ZERO, Blocks.FURNACE.defaultBlockState()) {

    fun burnTicks(stack: ItemStack): Int {
        val level = server.overworld()
        return burnTicks(getBurnDuration(level, stack), getSpeedMultiplier(level, stack))
    }
}
