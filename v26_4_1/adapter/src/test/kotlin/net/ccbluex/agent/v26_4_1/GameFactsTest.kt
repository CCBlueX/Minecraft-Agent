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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.minecraft.world.inventory.AbstractFurnaceMenu
import net.minecraft.world.inventory.BlastFurnaceMenu
import net.minecraft.world.inventory.SmokerMenu
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.inventory.FurnaceMenu as McFurnaceMenu

/**
 * What the library knows of the game's data comes from the game.
 *
 * @agent claude-opus-5-6
 */
class GameFactsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun stack(id: String) = Item.of(id).getDefaultInstance()

    @Test
    fun `a level brings the facts of its enchantments`() {
        TestLevel(TestWorld.flat()).toAgent()
        val riptide = Enchantment.of("riptide")
        val loyalty = Enchantment.of("loyalty")
        assertEquals(3, riptide.maxLevel)
        assertEquals(5, Enchantment.of("impaling").maxLevel)
        assertTrue(riptide.canEnchant(stack("trident")))
        assertFalse(riptide.canEnchant(stack("diamond_sword")))
        assertFalse(Enchantment.areCompatible(riptide, loyalty))
        assertFalse(Enchantment.areCompatible(loyalty, riptide))
        assertFalse(Enchantment.areCompatible(riptide, riptide))
        assertFalse(Enchantment.areCompatible(Enchantment.of("multishot"), Enchantment.of("piercing")))
        assertTrue(Enchantment.areCompatible(loyalty, Enchantment.of("channeling")))
        assertTrue(Enchantment.of("vanishing_curse").isCurse)
        assertFalse(riptide.isCurse)
        assertEquals(0, Enchantment.of("no_such_enchantment").maxLevel)
        assertFalse(Enchantment.of("no_such_enchantment").canEnchant(stack("trident")))
    }

    @Test
    fun `gear tells what repairs it`() {
        assertTrue(stack("elytra").isValidRepairItem(stack("phantom_membrane")))
        assertTrue(stack("golden_boots").isValidRepairItem(stack("gold_ingot")))
        assertFalse(stack("golden_boots").isValidRepairItem(stack("iron_ingot")))
    }

    @Test
    fun `each furnace tells what it smelts`() {
        val inventory = TestLevel(TestWorld.flat()).player(Vec3(0.5, 1.0, 0.5)).inventory
        fun smelted(menu: AbstractFurnaceMenu) = listOf("kelp", "raw_iron", "stone", "dirt")
            .filter { (menu.toAgent() as FurnaceMenu).canSmelt(stack(it)) }
        assertEquals(listOf("kelp", "raw_iron", "stone"), smelted(McFurnaceMenu(0, inventory)))
        assertEquals(listOf("raw_iron"), smelted(BlastFurnaceMenu(0, inventory)))
        assertEquals(listOf("kelp"), smelted(SmokerMenu(0, inventory)))
    }

    @Test
    fun `fuels burn as long as in the game`() {
        val ticks = mapOf(
            "coal" to 1_600, "dried_kelp_block" to 4_001, "lava_bucket" to 20_000, "bamboo" to 50, "oak_boat" to 1_200,
            "oak_planks" to 300, "crimson_planks" to 0, "diamond" to 0,
        )
        assertEquals(ticks, ticks.mapValues { (id, _) -> Item.of(id).burnDuration })
    }

    @Test
    fun `potions brew as in the game`() {
        val awkward = stack("potion").brewedWith(Item.of("nether_wart"))
        assertEquals("minecraft:awkward", awkward.potionId)
        val poison = awkward.brewedWith(Item.of("spider_eye"))
        assertEquals("minecraft:poison", poison.potionId)
        assertEquals("minecraft:long_poison", poison.brewedWith(Item.of("redstone")).potionId)
        assertEquals(Item.of("splash_potion"), poison.brewedWith(Item.of("gunpowder")).item)
        val fireResistance = awkward.brewedWith(Item.of("magma_cream"))
        assertTrue(fireResistance.brewedWith(Item.of("glowstone_dust")).isEmpty)
        assertTrue(awkward.brewedWith(Item.of("dirt")).isEmpty)
    }

    @Test
    fun `blocks tell how much of a blast they stop`() {
        val resistance = mapOf("end_stone" to 9f, "cobblestone" to 6f, "obsidian" to 1_200f)
        assertEquals(resistance, resistance.mapValues { (id, _) -> Block.of(id).explosionResistance })
    }
}
