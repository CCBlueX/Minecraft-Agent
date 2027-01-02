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

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.world.item.GridRecipe
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Recipes
import net.ccbluex.agent.world.item.SmeltingRecipe
import net.minecraft.core.HolderSet
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemStackTemplate
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CookingFuel
import net.minecraft.world.item.crafting.Ingredient
import net.minecraft.world.item.crafting.RecipePropertySet
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay
import net.minecraft.world.item.crafting.display.SlotDisplay
import net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import net.minecraft.world.item.Item as McItem

/**
 * The recipes and fuels of the game's own data pack, and what a server puts in their place.
 *
 * @agent claude-opus-5-6
 */
class RecipesTest {

    private val recipes = MinecraftBootstrap.recipes

    private fun item(name: String) = Item.of("minecraft:$name")

    private fun only(name: String): GridRecipe = recipes.of(item(name)).single()

    @Test
    fun `the grids of the game`() {
        val planks = Item.all().filterTo(HashSet()) { it.`is`(ItemTags.PLANKS) }
        val table = only("crafting_table")
        assertEquals(listOf(2, 1, false), listOf(table.width, table.count, table.needsTable))
        assertEquals(mapOf<Set<Item>, Int>(planks to 4), table.ingredients)

        val pickaxe = only("iron_pickaxe")
        assertEquals(List(3) { setOf(item("iron_ingot")) }, pickaxe.cells.take(3))
        assertEquals(listOf(null, setOf(item("stick")), null), pickaxe.cells.takeLast(3))
        assertTrue(pickaxe.needsTable)

        val furnace = only("furnace")
        assertEquals(listOf(3, 3, 8), listOf(furnace.width, furnace.height, furnace.cells.count { it != null }))
        assertEquals(listOf(4, 1), recipes.of(item("stick")).map { it.count }.sortedDescending())
        assertEquals(4, only("oak_planks").count)
        assertEquals(1, only("oak_planks").width)
        assertEquals(2, only("ender_eye").width)
        assertEquals(setOf(item("white_wool")), recipes.of(item("white_bed")).first { it.needsTable }.cells.first())
    }

    @Test
    fun `the furnace of the game`() {
        val results = listOf("raw_iron", "sand", "beef", "oak_log").map { recipes.smelted(item(it)) }
        assertEquals(listOf("iron_ingot", "glass", "cooked_beef", "charcoal").map(::item), results.map { it?.result })
        assertEquals(setOf(200), recipes.smelting.mapTo(HashSet()) { it.ticks })
        assertEquals(null, recipes.smelted(item("stick")))
    }

    @Test
    fun `the fuels of the game`() {
        val fuels = mapOf(
            "coal" to 1600, "oak_log" to 300, "stick" to 100, "lava_bucket" to 20000, "blaze_rod" to 2400,
            "crimson_planks" to 0, "warped_stem" to 0, "cobblestone" to 0,
        )
        assertEquals(fuels, fuels.mapValues { (name) -> item(name).getDefaultInstance().burnTicks })
    }

    @Test
    fun `a stack burns as long as its own component says`() {
        val stick = ItemStack(Items.STICK)
        stick.set(DataComponents.COOKING_FUEL, CookingFuel(ResolvableInt.Constant(5000), ResolvableFloat.Constant(1f)))
        assertEquals(5000, stick.toAgent().burnTicks)
        val fast = mapOf(2f to 10000, 0.5f to 2500, 0f to 5000)
        assertEquals(
            fast,
            fast.mapValues { (speed) ->
                val fuel = CookingFuel(ResolvableInt.Constant(5000), ResolvableFloat.Constant(speed))
                stick.set(DataComponents.COOKING_FUEL, fuel)
                stick.toAgent().burnTicks
            },
        )
        stick.remove(DataComponents.COOKING_FUEL)
        assertEquals(0, stick.toAgent().burnTicks)
    }

    private fun slot(item: McItem) =
        SlotDisplay.TagSlotDisplay(HolderSet.direct(BuiltInRegistries.ITEM.wrapAsHolder(item)))

    private fun result(item: McItem, count: Int) = SlotDisplay.ItemStackSlotDisplay(ItemStackTemplate(item, count))

    private fun station(item: McItem) = SlotDisplay.ItemSlotDisplay(BuiltInRegistries.ITEM.wrapAsHolder(item))

    private fun smelting(input: McItem, result: McItem, station: McItem, ticks: Int, count: Int = 1) =
        FurnaceRecipeDisplay(
            slot(input), SlotDisplay.AnyFuel.INSTANCE, result(result, count), station(station), ticks, 0f,
        )

    @Test
    fun `a furnace makes as many of a result as its recipe says`() {
        val own = listOf(smelting(Items.SAND, Items.DIAMOND, Items.FURNACE, 50, count = 3)).toAgent()
        assertEquals(listOf(SmeltingRecipe(setOf(item("sand")), item("diamond"), 3, 50)), own.smelting)
    }

    @Test
    fun `a furnace takes only what the server says`() {
        assertEquals(recipes, recipes.smeltingOnly(RecipePropertySet.EMPTY))
        val taken = recipes.smeltingOnly(RecipePropertySet.create(listOf(Ingredient.of(Items.SAND, Items.RAW_IRON))))
        assertEquals(recipes.crafting, taken.crafting)
        assertEquals(setOf(item("sand"), item("raw_iron")), taken.smelting.flatMapTo(HashSet()) { it.input })
        assertEquals(null, taken.smelted(item("red_sand")))
        assertEquals(0, recipes.smeltingOnly(RecipePropertySet.create(emptyList())).smelting.size)
    }

    @Test
    fun `recipes of a server come first`() {
        val bread = ShapelessCraftingRecipeDisplay(
            List(3) { slot(Items.POTATO) }, result(Items.BREAD, 2), station(Items.CRAFTING_TABLE),
        )
        val own = listOf(
            bread,
            smelting(Items.SAND, Items.DIAMOND, Items.FURNACE, 50),
            smelting(Items.STICK, Items.DIAMOND, Items.BLAST_FURNACE, 50),
        ).toAgent()
        val diamond = SmeltingRecipe(setOf(item("sand")), item("diamond"), 1, 50)
        assertEquals(listOf(diamond), own.smelting)

        val known = recipes.with(own)
        val potato = setOf(item("potato"))
        val potatoes = GridRecipe(item("bread"), 2, 2, listOf(potato, potato, potato, null))
        assertEquals(listOf(potatoes, only("bread")), known.of(item("bread")))
        assertEquals(diamond, known.smelted(item("sand")))
        val glass = known.smelting.filter { it.result == item("glass") }
        assertEquals(listOf(SmeltingRecipe(setOf(item("red_sand")), item("glass"), 1, 200)), glass)
    }

    @Test
    fun `items with components of their own are not the plain item`() {
        val named = ItemStack(Items.BREAD)
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Ration"))
        val ration = SlotDisplay.ItemStackSlotDisplay(ItemStackTemplate.fromStack(named))
        val table = station(Items.CRAFTING_TABLE)
        val own = listOf(
            ShapelessCraftingRecipeDisplay(listOf(slot(Items.POTATO)), ration, table),
            ShapelessCraftingRecipeDisplay(listOf(ration), result(Items.POTATO, 1), table),
            ShapelessCraftingRecipeDisplay(listOf(ration, slot(Items.STICK)), result(Items.POTATO, 1), table),
            FurnaceRecipeDisplay(
                ration, SlotDisplay.AnyFuel.INSTANCE, result(Items.COAL, 1), station(Items.FURNACE), 200, 0f,
            ),
        ).toAgent()
        assertEquals(0 to 0, own.crafting.size to own.smelting.size)
    }

    @Test
    fun `recipes of the game sent by a server change nothing`() {
        val known = recipes.with(Recipes(recipes.crafting.take(50), recipes.smelting.take(5)))
        assertNotSame(recipes, known)
        assertEquals(recipes.crafting, known.crafting)
        assertEquals(recipes.smelting, known.smelting)
    }
}
