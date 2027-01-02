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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.skills.craft

import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Recipes
import net.ccbluex.agent.world.item.SmeltingRecipe
import net.minecraft.world.SimpleContainer
import net.minecraft.world.inventory.FurnaceMenu
import net.minecraft.world.inventory.SimpleContainerData
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.slf4j.helpers.NOPLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.inventory.ContainerInput as McContainerInput

/**
 * What goes into a furnace and comes back out of it.
 *
 * @agent claude-opus-5-6
 */
class SmeltingTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    /**
     * A player beside an open furnace that smelts by [recipe], whatever the agent knows of it.
     */
    private class Kitchen(
        private val recipe: SmeltingRecipe = checkNotNull(MinecraftBootstrap.recipes.smelted(RAW_IRON)),
        known: Recipes = MinecraftBootstrap.recipes,
    ) {
        val furnace = SimpleContainer(3)
        val player = TestLevel(TestWorld.flat().set(1, 1, 0, Blocks.FURNACE.defaultBlockState()))
            .player(TestWorld.feet(0, 1, 0))
        private val menu = FurnaceMenu(1, player.inventory, furnace, SimpleContainerData(4))
        private val open = FakeAgentBody(player).also {
            it.recipes = known
            it.containerMenu = menu.toAgent()
        }
        private val body = object : AgentBody by open {
            override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) =
                menu.clicked(containerSlot, button, McContainerInput.valueOf(type.name), this@Kitchen.player)
        }
        private var burning = 0
        private var cooked = 0

        private fun tick() {
            val input = furnace.getItem(0)
            val result = furnace.getItem(2)
            val limit = recipe.result.toMinecraft().defaultInstance.maxStackSize
            val canSmelt = !input.isEmpty && result.count + recipe.count <= limit
            if (burning > 0) burning--
            if (burning == 0 && canSmelt) burning = furnace.removeItem(1, 1).toAgent().burnTicks
            if (burning == 0 || !canSmelt || ++cooked < recipe.ticks) return
            cooked = 0
            furnace.removeItem(0, 1)
            furnace.setItem(2, ItemStack(recipe.result.toMinecraft(), result.count + recipe.count))
        }

        /**
         * How many results the agent says it took of [count], and after how many ticks.
         */
        fun smelt(count: Int, vararg fuels: Item = arrayOf(COAL)): Pair<Int?, Int> {
            val agent = Agent(body, Navigator(body), Skills())
            val scope = TickScope(NOPLogger.NOP_LOGGER)
            var taken: Int? = null
            scope.launch { taken = agent.smelt(setOf(RAW_IRON), count, fuels.asList()) }
            var ticks = 0
            while (taken == null && ticks < 2_000) {
                ticks++
                tick()
                agent.tick()
                scope.tick()
            }
            return taken to ticks
        }

        fun carried(item: Item): Int = player.inventory.countItem(item.toMinecraft())
    }

    private companion object {
        val RAW_IRON = Items.RAW_IRON.toAgent()
        val COAL = Items.COAL.toAgent()
        val IRON = Items.IRON_INGOT.toAgent()
    }

    @Test
    fun `the fuel left over comes back`() {
        val kitchen = Kitchen()
        kitchen.player.inventory.add(ItemStack(Items.RAW_IRON, 3))
        kitchen.player.inventory.add(ItemStack(Items.COAL, 2))
        kitchen.furnace.setItem(1, ItemStack(Items.COAL, 3))
        assertEquals(2, kitchen.smelt(count = 2).first)
        assertEquals(listOf(1, 2, 4), listOf(RAW_IRON, IRON, COAL).map(kitchen::carried))
        assertTrue(kitchen.furnace.isEmpty)
    }

    @Test
    fun `fuel in the offhand is out of reach of the furnace`() {
        val kitchen = Kitchen()
        kitchen.player.inventory.add(ItemStack(Items.RAW_IRON, 2))
        kitchen.player.inventory.setItem(40, ItemStack(Items.COAL, 2))
        val (taken, ticks) = kitchen.smelt(count = 2)
        assertEquals(0, taken)
        assertTrue(ticks < 50, "after $ticks ticks")
    }

    @Test
    fun `what does not burn is no fuel`() {
        val kitchen = Kitchen()
        kitchen.player.inventory.add(ItemStack(Items.RAW_IRON, 1))
        kitchen.player.inventory.add(ItemStack(Items.STONE, 8))
        kitchen.player.inventory.add(ItemStack(Items.COAL, 1))
        assertEquals(1, kitchen.smelt(count = 1, Items.STONE.toAgent(), COAL).first)
        assertEquals(8, kitchen.carried(Items.STONE.toAgent()))
    }

    @Test
    fun `only what fits into the inventory was taken`() {
        val kitchen = Kitchen()
        for (slot in 0 until 36) kitchen.player.inventory.setItem(slot, ItemStack(Items.COBBLESTONE, 64))
        kitchen.player.inventory.setItem(0, ItemStack(Items.IRON_INGOT, 63))
        kitchen.furnace.setItem(0, ItemStack(Items.RAW_IRON, 2))
        kitchen.furnace.setItem(1, ItemStack(Items.COAL, 2))
        assertEquals(1, kitchen.smelt(count = 2).first)
        assertEquals(64, kitchen.carried(IRON))
        assertEquals(1, kitchen.furnace.getItem(2).count)
    }

    @Test
    fun `an input without a known recipe is smelted as long as most`() {
        val kitchen = Kitchen(known = Recipes.EMPTY)
        kitchen.player.inventory.add(ItemStack(Items.RAW_IRON, 2))
        kitchen.player.inventory.add(ItemStack(Items.COAL, 1))
        assertEquals(2, kitchen.smelt(count = 2).first)
        assertEquals(2, kitchen.carried(IRON))
    }

    @Test
    fun `a slot of results that fills up is emptied meanwhile`() {
        val pearls = SmeltingRecipe(setOf(RAW_IRON), Items.ENDER_PEARL.toAgent(), count = 7, ticks = 100)
        val kitchen = Kitchen(pearls, Recipes(emptyList(), listOf(pearls)))
        kitchen.player.inventory.add(ItemStack(Items.RAW_IRON, 5))
        kitchen.player.inventory.add(ItemStack(Items.COAL, 1))
        assertEquals(35, kitchen.smelt(count = 5).first)
        assertEquals(35, kitchen.carried(Items.ENDER_PEARL.toAgent()))
    }
}
