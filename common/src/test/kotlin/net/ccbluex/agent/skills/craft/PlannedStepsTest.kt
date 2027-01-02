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

package net.ccbluex.agent.skills.craft

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.gather.Prey
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The steps the recipes of the game lead to, one by one and played to the end of the plan.
 *
 * @agent claude-opus-5-6
 */
class PlannedStepsTest {

    private val recipes = MinecraftBootstrap.recipes

    init {
        TestInventories.bootstrap()
    }

    private fun next(carried: Map<Item, Int>, wanted: Item, count: Int = 1): Step? {
        val stacks = carried.filterValues { it > 0 }.map { (item, count) -> TestInventories.stack(item, count) }
        return nextStep(setOf(wanted), count, recipes, stacks, tableNear = false, furnaceNear = false)
    }

    private fun items(text: String): Map<Item, Int> = text.split(", ").filter { it.isNotEmpty() }.associate {
        val (count, name) = it.split(" ")
        Item.of(name) to count.toInt()
    }

    private fun name(item: Item) = item.id.removePrefix("minecraft:")

    private fun show(step: Step?): String = when (step) {
        null -> "done"
        is Step.Gather -> "gather ${step.count} ${step.resource.name.lowercase()}"
        is Step.Hunt -> if (step.prey === Prey.WOOL) "hunt wool" else "hunt"
        is Step.Craft -> "craft ${step.recipe.count * step.times} ${name(step.recipe.result)}"
        is Step.Smelt -> "smelt ${step.count} ${name(step.input.single())}"
        is Step.Stuck -> "stuck"
    }

    @Test
    fun `the next step`() {
        val stations = "1 crafting_table, 1 furnace"
        val steps = listOf(
            Triple("wooden_pickaxe", "", "gather 6 logs"),
            Triple("wooden_pickaxe", "6 birch_log", "craft 4 birch_planks"),
            Triple("wooden_pickaxe", "7 birch_planks", "craft 1 crafting_table"),
            Triple("wooden_pickaxe", "7 birch_planks, 2 stick", "craft 1 crafting_table"),
            Triple("wooden_pickaxe", "3 oak_planks, 2 stick, 1 crafting_table", "craft 1 wooden_pickaxe"),
            Triple("wooden_pickaxe", "1 wooden_pickaxe", "done"),
            Triple("stone_pickaxe", "1 wooden_pickaxe, 2 stick, 1 crafting_table", "gather 16 stone"),
            Triple("stone_pickaxe", "1 wooden_pickaxe", "gather 6 logs"),
            Triple("iron_pickaxe", "1 stone_pickaxe, 20 cobblestone, 1 crafting_table, 4 stick", "craft 1 furnace"),
            Triple("iron_pickaxe", "1 stone_pickaxe, $stations, 4 stick", "gather 6 logs"),
            Triple("iron_pickaxe", "1 stone_pickaxe, $stations, 4 stick, 1 coal", "gather 3 iron"),
            Triple("iron_pickaxe", "1 copper_pickaxe, $stations, 4 stick, 1 coal", "gather 3 iron"),
            Triple("iron_pickaxe", "1 golden_pickaxe, $stations, 4 stick, 1 coal", "gather 16 stone"),
            Triple("iron_pickaxe", "$stations, 4 stick, 1 coal, 3 raw_iron", "smelt 3 raw_iron"),
            Triple("iron_pickaxe", "5 iron_nugget, 1 stone_pickaxe, $stations, 4 stick, 1 coal", "gather 3 iron"),
            Triple("iron_pickaxe", "1 iron_block, 1 crafting_table, 4 stick", "craft 9 iron_ingot"),
            Triple("iron_pickaxe", "1 iron_ingot, 1 stone_pickaxe, $stations, 2 stick, 1 coal", "gather 3 iron"),
            Triple("iron_block", "9 iron_ingot, 1 crafting_table", "craft 1 iron_block"),
            Triple("iron_ingot", "64 iron_nugget, 1 crafting_table", "craft 1 iron_ingot"),
            Triple("bread", "3 wheat, 1 crafting_table", "craft 1 bread"),
            Triple("bread", "1 hay_block, 1 crafting_table", "craft 9 wheat"),
            Triple("white_bed", "3 oak_planks, 1 crafting_table", "hunt wool"),
            Triple("white_bed", "3 oak_planks, 1 crafting_table, 12 string", "craft 3 white_wool"),
            Triple("charcoal", "1 oak_log, 1 coal, 1 furnace", "smelt 1 oak_log"),
            Triple("diamond_chestplate", "1 iron_pickaxe, 1 crafting_table", "gather 8 diamond"),
            Triple("torch", "1 coal", "gather 6 logs"),
            Triple("torch", "2 oak_log, 1 stick, 1 furnace", "smelt 1 oak_log"),
            Triple("bucket", "1 iron_pickaxe, $stations, 8 coal", "gather 3 iron"),
            Triple("anvil", "3 iron_block, 1 stone_pickaxe, $stations", "gather 6 logs"),
            Triple("iron_chain", "1 iron_ingot, 1 iron_pickaxe, $stations, 1 coal", "gather 3 iron"),
            Triple("crafter", "5 iron_ingot, 2 redstone, 1 dropper, 1 crafting_table", "gather 6 logs"),
            Triple("chest_minecart", "1 iron_pickaxe, 27 iron_ingot", "gather 6 logs"),
            Triple("tnt", "1 crafting_table", "stuck"),
            Triple("golden_apple", "", "stuck"),
            Triple("stick", "1 bamboo", "gather 6 logs"),
            Triple("stick", "2 bamboo", "craft 1 stick"),
        )
        val planned = steps.map { (wanted, carried) ->
            Triple(wanted, carried, show(next(items(carried), Item.of(wanted))))
        }
        assertEquals(steps.joinToString("\n"), planned.joinToString("\n"))
    }

    private fun MutableMap<Item, Int>.remove(items: Set<Item>, count: Int) {
        val missing = items.fold(count) { missing, item ->
            val taken = minOf(missing, this[item] ?: 0)
            merge(item, -taken, Int::plus)
            missing - taken
        }
        assertEquals(0, missing, "missing of $items")
    }

    private fun MutableMap<Item, Int>.burn(fuels: List<Item>, ticks: Int) {
        var left = ticks
        for (fuel in fuels) {
            while (left > 0 && (this[fuel] ?: 0) > 0) {
                merge(fuel, -1, Int::plus)
                left -= fuel.getDefaultInstance().burnTicks
            }
        }
        assertTrue(left <= 0, "the fire goes out with $left ticks left")
    }

    private fun MutableMap<Item, Int>.take(step: Step) {
        val (made, count) = when (step) {
            is Step.Gather -> (Items.OAK_LOG.takeIf { it in step.resource.drops } ?: step.resource.drops.first()) to
                step.count
            is Step.Hunt -> Item.of("white_wool") to 1
            is Step.Craft -> {
                step.recipe.ingredients.forEach { (items, count) -> remove(items, count * step.times) }
                assertTrue(!step.recipe.needsTable || (this[Items.CRAFTING_TABLE] ?: 0) > 0, "no table for $step")
                step.recipe.result to step.recipe.count * step.times
            }
            is Step.Smelt -> {
                remove(step.input, step.count)
                assertTrue((this[Items.FURNACE] ?: 0) > 0, "no furnace for $step")
                val recipe = checkNotNull(recipes.smelted(step.input.single()))
                burn(step.fuels, recipe.ticks * step.count)
                recipe.result to recipe.count * step.count
            }
            is Step.Stuck -> error("$step")
        }
        merge(made, count, Int::plus)
    }

    /**
     * Whether the steps to [count] of [wanted] lead there from [carried], in a land where only oaks grow; fails when
     * they never end or need what is not there.
     */
    private fun isObtained(carried: Map<Item, Int>, wanted: Item, count: Int): Boolean {
        val items = HashMap(carried)
        var last = emptyList<Step>()
        repeat(100) {
            val step = next(items, wanted, count) ?: return true
            if (step is Step.Stuck || step is Step.Gather && last == listOf(step, step)) return false
            last = (last + step).takeLast(2)
            items.take(step)
        }
        error("no end to $count $wanted from $carried")
    }

    @Test
    fun `what can be made is made`() {
        val wanted = listOf(
            "1 shield" to "",
            "2 chest" to "",
            "3 white_bed" to "",
            "1 barrel" to "3 cherry_log",
            "1 barrel" to "1 crafting_table",
            "1 chiseled_bookshelf" to "4 birch_planks, 1 crafting_table",
            "1 iron_ingot" to "1 stone_pickaxe",
            "2 charcoal" to "1 furnace, 1 oak_wood, 3 birch_log",
            "4 baked_potato" to "4 potato",
        )
        val missing = wanted.filterNot { (wanted, carried) ->
            val (item, count) = items(wanted).entries.single()
            isObtained(items(carried), item, count)
        }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun `diamonds do not become a pickaxe for cobblestone`() {
        val step = next(items("1 crafting_table, 8 diamond, 4 stick"), Item.of("furnace"))
        assertEquals("gather 6 logs", show(step))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "1 iron_ingot, 1 stone_pickaxe, 1 crafting_table, 8 coal",
            "27 iron_ingot, 1 redstone_block, 20 gold_nugget",
            "9 wheat, 9 coal, 1 iron_block, 8 diamond",
            "8 oak_log, 4 stick, 1 furnace",
            "3 cherry_log, 4 birch_planks, 1 oak_wood",
            "1 iron_pickaxe, 1 iron_sword, 1 golden_helmet",
        ],
    )
    fun `every plan ends, and owning something never makes an item unobtainable`(carried: String) {
        val wanted = recipes.crafting.map { it.result }.distinct().sortedBy { it.id }
        val lost = wanted.withIndex().filter { (index, item) ->
            val count = 1 + index % 2 * 2
            index % 11 == 0 && !isObtained(items(carried), item, count) && isObtained(emptyMap(), item, count)
        }
        assertEquals(emptyList(), lost)
    }
}
