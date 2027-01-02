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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.minecraft.server.v1_8_R3.ContainerFurnace
import net.minecraft.server.v1_8_R3.DispenserRegistry
import net.minecraft.server.v1_8_R3.InventorySubcontainer
import net.minecraft.server.v1_8_R3.PlayerInventory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.server.v1_8_R3.Enchantment as McEnchantment
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack
import net.minecraft.server.v1_8_R3.Items as McItems

/**
 * What the library knows of 1.8's data comes from the server's code.
 *
 * @agent claude-opus-5-6
 */
class GameFactsTest {

    @BeforeTest
    fun bootstrap() {
        DispenserRegistry.c()
        defineGameTypes()
    }

    private fun stack(id: String) = Item.of(id).getDefaultInstance()

    @Test
    fun `enchantments have the facts of 1_8`() {
        val sharpness = Enchantment.of("sharpness")
        assertEquals(5, sharpness.maxLevel)
        assertEquals(3, Enchantment.of("lure").maxLevel)
        assertTrue(sharpness.canEnchant(stack("diamond_sword")))
        assertFalse(sharpness.canEnchant(stack("bow")))
        assertFalse(Enchantment.areCompatible(sharpness, Enchantment.of("smite")))
        assertFalse(Enchantment.areCompatible(Enchantment.of("fortune"), Enchantment.of("silk_touch")))
        assertTrue(Enchantment.areCompatible(sharpness, Enchantment.of("looting")))
        assertEquals(0, Enchantment.of("mending").maxLevel)
    }

    @Test
    fun `reads enchantments by their modern names`() {
        val sword = McItemStack(McItems.DIAMOND_SWORD, 1).apply { addEnchantment(McEnchantment.LOOT_BONUS_MOBS, 3) }
        val view = StackView.of(sword)
        assertEquals(mapOf(Enchantment.of("looting") to 3), view.enchantments)
        assertEquals(3, view.getEnchantmentLevel(Enchantment.of("looting")))
    }

    @Test
    fun `gear tells what repairs it on 1_8`() {
        assertTrue(stack("iron_boots").isValidRepairItem(stack("iron_ingot")))
        assertFalse(stack("iron_boots").isValidRepairItem(stack("diamond")))
    }

    @Test
    fun `a furnace tells what it smelts on 1_8`() {
        val inventory = PlayerInventory(null)
        val menu = ContainerFurnace(inventory, InventorySubcontainer("furnace", true, 3)).toAgent(inventory)
        assertTrue((menu as FurnaceMenu).canSmelt(stack("potato")))
        assertFalse(menu.canSmelt(stack("diamond_sword")))
    }
}
