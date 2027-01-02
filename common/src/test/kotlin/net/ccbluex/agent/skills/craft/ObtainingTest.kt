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
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.GridRecipe
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.ccbluex.agent.world.item.Recipes
import net.ccbluex.agent.world.item.SmeltingRecipe
import net.minecraft.core.HolderSet
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.item.component.CookingFuel
import net.minecraft.world.item.component.Tool
import net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.Items as McItems
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * The next step towards items, planned from the inventory alone, as after a restart at any point of the way.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class ObtainingTest {

    init {
        TestInventories.bootstrap()
    }

    private fun next(
        item: Item,
        vararg carried: Pair<Item, Int>,
        tableNear: Boolean = false,
        furnaceNear: Boolean = false,
    ) = next(item, carried.map { (item, count) -> TestInventories.stack(item, count) }, tableNear, furnaceNear)

    private fun next(
        item: Item,
        carried: List<ItemStack>,
        tableNear: Boolean = false,
        furnaceNear: Boolean = false,
        recipes: Recipes = MinecraftBootstrap.recipes,
        count: Int = 1,
    ) = nextStep(setOf(item), count, recipes, carried, tableNear, furnaceNear)

    private fun crafts(step: Step?): Item = assertIs<Step.Craft>(step).recipe.result

    @Test
    fun `nothing to do for what it carries`() {
        assertNull(next(Items.CRAFTING_TABLE, Items.CRAFTING_TABLE to 1))
    }

    @Test
    fun `a crafting table starts from logs, which become the planks of their wood`() {
        assertEquals(Step.Gather(Resource.LOGS, 6), next(Items.CRAFTING_TABLE))
        assertEquals(Item.of("birch_planks"), crafts(next(Items.CRAFTING_TABLE, Item.of("birch_log") to 3)))
        assertEquals(Items.CRAFTING_TABLE, crafts(next(Items.CRAFTING_TABLE, Item.of("oak_planks") to 4)))
    }

    @Test
    fun `a wooden pickaxe needs sticks first, then the table it carries`() {
        val sticks = next(Items.WOODEN_PICKAXE, Items.CRAFTING_TABLE to 1, Item.of("oak_planks") to 5)
        assertEquals(Items.STICK, crafts(sticks))
        assertEquals(
            Items.WOODEN_PICKAXE,
            crafts(next(Items.WOODEN_PICKAXE, Items.CRAFTING_TABLE to 1, Item.of("oak_planks") to 3, Items.STICK to 2)),
        )
    }

    @Test
    fun `stone needs a pickaxe`() {
        assertEquals(Step.Gather(Resource.STONE, 16), next(Items.COBBLESTONE, Items.WOODEN_PICKAXE to 1))
        val sticks = next(Items.COBBLESTONE, Items.CRAFTING_TABLE to 1, Item.of("oak_planks") to 5)
        assertEquals(Items.STICK, crafts(sticks))
    }

    @Test
    fun `a wooden pickaxe cannot mine iron, so the stone pickaxe comes first`() {
        val carried = arrayOf(
            Items.WOODEN_PICKAXE to 1,
            Items.COBBLESTONE to 3,
            Items.STICK to 2,
            Items.CRAFTING_TABLE to 1,
        )
        assertEquals(Step.Gather(Resource.LOGS, 6), next(Items.IRON_INGOT, *carried))
        assertEquals(Items.STONE_PICKAXE, crafts(next(Items.IRON_INGOT, *carried, furnaceNear = true)))
        val stations = arrayOf(Items.STONE_PICKAXE to 1, Items.FURNACE to 1, Items.COAL to 1)
        assertEquals(Step.Gather(Resource.IRON, 3), next(Items.IRON_INGOT, *stations))
        assertEquals(Step.Gather(Resource.LOGS, 6), next(Items.IRON_INGOT, Items.STONE_PICKAXE to 1))
    }

    @Test
    fun `an ingot needs raw iron, a furnace and fuel, in that order`() {
        val pickaxe = Items.STONE_PICKAXE to 1
        val furnaceStep = next(
            Items.IRON_INGOT,
            pickaxe,
            Items.RAW_IRON to 3,
            Items.COBBLESTONE to 9,
            Items.CRAFTING_TABLE to 1,
        )
        assertEquals(Items.FURNACE, crafts(furnaceStep))
        val logsStep = next(Items.IRON_INGOT, pickaxe, Items.RAW_IRON to 3, furnaceNear = true)
        assertEquals(Step.Gather(Resource.LOGS, 6), logsStep)
        val smeltStep = next(
            Items.IRON_INGOT,
            pickaxe,
            Items.RAW_IRON to 3,
            Items.COAL to 1,
            Items.OAK_LOG to 1,
            furnaceNear = true,
        )
        val smelt = assertIs<Step.Smelt>(smeltStep)
        assertEquals(1, smelt.count)
        assertEquals(listOf(Items.COAL, Items.OAK_LOG), smelt.fuels)
    }

    @Test
    fun `a bed needs wool, which sheep give`() {
        val woolStep = next(Item.of("white_bed"), Item.of("oak_planks") to 3, Items.CRAFTING_TABLE to 1)
        assertEquals(Step.Hunt(Prey.WOOL), woolStep)
    }

    @Test
    fun `an item no recipe makes is out of reach`() {
        assertIs<Step.Stuck>(next(Items.ELYTRA))
    }

    @Test
    fun `charcoal comes from logs alone, which burn as well`() {
        val furnace = TestInventories.stack(Items.FURNACE)
        fun next(logs: Int) = next(Items.CHARCOAL, listOf(furnace, TestInventories.stack(Items.OAK_LOG, logs)))
        assertEquals(Step.Gather(Resource.LOGS, 6), next(1))
        assertEquals(Step.Smelt(setOf(Items.OAK_LOG), 1, listOf(Items.OAK_LOG)), next(2))
    }

    @Test
    fun `nether wood does not burn, so it gathers logs that do`() {
        val carried = arrayOf(
            Items.STONE_PICKAXE to 1,
            Items.RAW_IRON to 3,
            Item.of("crimson_planks") to 16,
            Item.of("warped_stem") to 16,
        )
        assertEquals(Step.Gather(Resource.LOGS, 6), next(Items.IRON_INGOT, *carried, furnaceNear = true))
        val smelt = next(Items.IRON_INGOT, *carried, Items.OAK_LOG to 2, furnaceNear = true)
        assertEquals(listOf(Items.OAK_LOG), assertIs<Step.Smelt>(smelt).fuels)
    }

    @Test
    fun `it crafts by the recipes of the server`() {
        val hay = listOf(TestInventories.stack(Item.of("hay_block")))
        val bread = GridRecipe(Item.of("bread"), 2, 1, listOf(setOf(Item.of("hay_block"))))
        val own = MinecraftBootstrap.recipes.with(Recipes(listOf(bread), emptyList()))
        assertEquals(Step.Craft(bread, 1), next(bread.result, hay, recipes = own))

        val slow = SmeltingRecipe(setOf(Items.RAW_IRON), Items.IRON_INGOT, 1, 2000)
        val slower = MinecraftBootstrap.recipes.with(Recipes(emptyList(), listOf(slow)))
        val ore = listOf(TestInventories.stack(Items.RAW_IRON), TestInventories.stack(Items.COAL))
        assertIs<Step.Smelt>(next(Items.IRON_INGOT, ore, furnaceNear = true))
        assertEquals(Step.Gather(Resource.LOGS, 6), next(Items.IRON_INGOT, ore, furnaceNear = true, recipes = slower))
    }

    @Test
    fun `it starts nothing that it cannot finish`() {
        val (sponge, slime, feather, lead) = listOf("sponge", "slime_ball", "feather", "lead").map(Item::of)
        val recipes = Recipes(
            listOf(
                GridRecipe.shapeless(slime, 1, listOf(setOf(sponge))),
                GridRecipe.shapeless(lead, 1, List(3) { setOf(slime) }),
            ),
            listOf(SmeltingRecipe(setOf(feather), lead, 1, 200)),
        )
        fun next(sponges: Int): Step? {
            val carried = listOf(sponge to sponges, feather to 1, Items.COAL to 1)
            val stacks = carried.map { (item, count) -> TestInventories.stack(item, count) }
            return next(lead, stacks, furnaceNear = true, recipes = recipes)
        }
        assertEquals(slime, crafts(next(3)))
        assertEquals(Step.Smelt(setOf(feather), 1, listOf(Items.COAL)), next(1))
    }

    @Test
    fun `it smelts only as often as the results of the server need`() {
        val rich = SmeltingRecipe(setOf(Items.RAW_IRON), Items.IRON_INGOT, 3, 200)
        val own = MinecraftBootstrap.recipes.with(Recipes(emptyList(), listOf(rich)))
        val carried = listOf(TestInventories.stack(Items.RAW_IRON, 5), TestInventories.stack(Items.COAL))
        fun inputs(ingots: Int, recipes: Recipes) =
            assertIs<Step.Smelt>(next(Items.IRON_INGOT, carried, furnaceNear = true, recipes = recipes, count = ingots))
                .count
        assertEquals(listOf(1, 2, 5), listOf(3, 4, 15).map { inputs(it, own) })
        assertEquals(4, inputs(4, MinecraftBootstrap.recipes))
    }

    @Test
    fun `it burns a stack for as long as the stack says`() {
        fun smelts(burnTicks: Int): Boolean {
            val coal = McItemStack(McItems.COAL)
            val fuel = CookingFuel(ResolvableInt.Constant(burnTicks), ResolvableFloat.Constant(1f))
            coal.set(DataComponents.COOKING_FUEL, fuel)
            val ore = TestInventories.stack(Items.RAW_IRON)
            return next(Items.IRON_INGOT, listOf(ore, coal.toAgent()), furnaceNear = true) is Step.Smelt
        }
        assertEquals(listOf(false, true), listOf(199, 200).map(::smelts))
    }

    @Test
    fun `it mines with whatever the block drops for`() {
        val stick = McItemStack(McItems.STICK)
        val blocks = HolderSet.direct(BuiltInRegistries.BLOCK.wrapAsHolder(McBlocks.IRON_ORE))
        val rule = Tool.Rule.minesAndDrops(blocks, 4f)
        val carried = listOf(Items.FURNACE, Items.COAL).map { TestInventories.stack(it) }
        fun next() = next(Items.IRON_INGOT, carried + stick.toAgent())
        assertEquals(Step.Gather(Resource.LOGS, 6), next())
        stick.set(DataComponents.TOOL, Tool(listOf(rule), 1f, 1, true))
        assertEquals(Step.Gather(Resource.IRON, 3), next())
    }
}
