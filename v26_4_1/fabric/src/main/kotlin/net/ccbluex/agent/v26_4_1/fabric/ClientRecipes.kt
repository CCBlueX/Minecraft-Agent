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

package net.ccbluex.agent.v26_4_1.fabric

import net.ccbluex.agent.v26_4_1.VanillaPack
import net.ccbluex.agent.v26_4_1.defineFuels
import net.ccbluex.agent.v26_4_1.smeltingOnly
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.Recipes
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.item.crafting.RecipePropertySet
import org.slf4j.LoggerFactory
import java.util.concurrent.CompletableFuture

/**
 * What the connected server lets the player make, as far as it tells: the recipes it put into the recipe book, and
 * the game's own for everything else, but for what its furnaces do not take.
 *
 * @agent claude-opus-5-6
 */
internal class ClientRecipes {

    private var known: Pair<Any, Recipes>? = null

    fun of(player: LocalPlayer): Recipes {
        val book = player.recipeBook.collections
        val inputs = player.connection.recipes().propertySet(RecipePropertySet.FURNACE_INPUT)
        val source = Triple(player.connection, book, inputs)
        known?.let { (at, recipes) -> if (at == source) return recipes }
        val vanilla = pack.join()?.recipes.orEmpty().toAgent()
        val sent = book.flatMap { it.recipes }.map { it.display() }.toAgent()
        return vanilla.smeltingOnly(inputs).with(sent).also { known = source to it }
    }

    companion object {
        private val pack: CompletableFuture<VanillaPack?> by lazy {
            VanillaPack.load().exceptionally { error ->
                LoggerFactory.getLogger("Agent/Recipes").error("Could not read the game's recipes", error)
                null
            }
        }

        init {
            defineFuels { pack.join()?.burnTicks(it) ?: 0 }
        }

        /**
         * Reads the game's own recipes in the background, which takes about a second once.
         */
        fun prepare() {
            pack
        }
    }
}
