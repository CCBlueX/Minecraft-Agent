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

import net.ccbluex.agent.skills.craft.GridRecipe
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.CraftingMenu
import net.ccbluex.agent.world.Slot
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * A crafting table that crafts what [GridRecipes] knows.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpCrafting(server: MockSmpServer) : MockStation(server, size = 10, resultSlot = 0) {

    override fun view(): ContainerMenu = object : View(), CraftingMenu {
        override val gridWidth: Int = 3
        override val gridHeight: Int = 3
        override val resultSlot: Slot get() = slots.first()
        override val inputGridSlots: List<Slot> get() = slots.subList(1, 10)
    }

    override fun takeResult(type: ContainerInput) {
        when {
            type == ContainerInput.QUICK_MOVE -> server.mcPlayer.inventory.add(items[0])
            carried.isEmpty -> carried = items[0]
            else -> return
        }
        for (slot in 1..9) items[slot].shrink(1)
    }

    override fun changed() {
        val recipe = GridRecipes.all.firstOrNull(::isLaidOut)
        items[0] = if (recipe == null) McItemStack.EMPTY else McItemStack(recipe.result.toMinecraft(), recipe.count)
    }

    private fun isLaidOut(recipe: GridRecipe): Boolean = (0 until 9).all { cell ->
        val (x, y) = cell % 3 to cell / 3
        val expected = if (x < recipe.width) recipe.cells.getOrNull(y * recipe.width + x) else null
        val actual = items[cell + 1]
        if (expected == null) actual.isEmpty else !actual.isEmpty && actual.item.toAgent() in expected
    }
}
