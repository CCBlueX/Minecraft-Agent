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

package net.ccbluex.agent.world.item

/**
 * A furnace makes [count] of [result] out of one of [input] in [ticks].
 *
 * @agent claude-opus-5-6
 */
public data class SmeltingRecipe(
    public val input: Set<Item>,
    public val result: Item,
    public val count: Int,
    public val ticks: Int,
)

/**
 * What the server lets players make in a grid and, in [smelting], in a furnace, as far as the host knows it; a grid
 * recipe with an ingredient nobody can have is left out.
 *
 * @agent claude-opus-5-6
 */
public class Recipes(crafting: List<GridRecipe>, public val smelting: List<SmeltingRecipe>) {

    public val crafting: List<GridRecipe> = crafting.filter {
        it.ingredients.isNotEmpty() && emptySet() !in it.ingredients
    }

    private val byResult = this.crafting.groupBy { it.result }

    /**
     * The grid recipes that make [item].
     */
    public fun of(item: Item): List<GridRecipe> = byResult[item].orEmpty()

    /**
     * What a furnace makes of [input]; null when it does not smelt.
     */
    public fun smelted(input: Item): SmeltingRecipe? = smelting.firstOrNull { input in it.input }

    /**
     * These recipes behind the ones a server told of, which it may have put in their place.
     */
    public fun with(server: Recipes): Recipes {
        val inputs = server.smelting.flatMapTo(HashSet()) { it.input }
        val left = smelting.map { it.copy(input = it.input - inputs) }.filter { it.input.isNotEmpty() }
        return Recipes((server.crafting + crafting).distinct(), server.smelting + left)
    }

    public companion object {
        @JvmField
        public val EMPTY: Recipes = Recipes(emptyList(), emptyList())
    }
}
