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

import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.world.item.Items
import net.minecraft.server.v1_8_R3.DispenserRegistry
import net.minecraft.server.v1_8_R3.NBTTagCompound
import net.minecraft.server.v1_8_R3.NBTTagList
import net.minecraft.server.v1_8_R3.NBTTagString
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.server.v1_8_R3.ItemStack as McItemStack
import net.minecraft.server.v1_8_R3.Items as McItems

/**
 * Verifies 1.8.8 [StackView] tooltip (`hoverName`, `lore`) and container NBT (`containerItems`) parity with
 * [PriceParser] and modern adapters.
 *
 * @agent gemini-4-neon
 */
class StackViewTooltipTest {

    @BeforeTest
    fun bootstrap() {
        DispenserRegistry.c()
        defineGameTypes()
    }

    @Test
    fun `reads custom hoverName, lore and parses auction tooltip prices on 1_8_8`() {
        val raw = McItemStack(McItems.DIAMOND, 4)
        val display = NBTTagCompound().apply {
            setString("Name", "§bAuction Diamonds")
            val loreList = NBTTagList().apply {
                add(NBTTagString("§aPrice: §f$1.6K"))
                add(NBTTagString("§7Seller: §eLegacyMerchant"))
            }
            set("Lore", loreList)
        }
        raw.tag = NBTTagCompound().apply { set("display", display) }

        val view = StackView.of(raw)
        assertEquals(Items.DIAMOND, view.item)
        assertEquals(4, view.count)
        assertEquals("§bAuction Diamonds", view.hoverName)
        assertEquals(listOf("§aPrice: §f$1.6K", "§7Seller: §eLegacyMerchant"), view.lore)

        val parsed = PriceParser.DEFAULT.parseTooltip(view)
        assertEquals(1_600.0, parsed.price)
        assertEquals("LegacyMerchant", parsed.seller)
    }

    @Test
    fun `reads nested BlockEntityTag containerItems cleanly on 1_8_8`() {
        val chest = McItemStack(McItems.GOLD_INGOT, 1)
        val nested = NBTTagCompound()
        McItemStack(McItems.EMERALD, 12).save(nested)
        val itemsList = NBTTagList().apply { add(nested) }
        val blockEntity = NBTTagCompound().apply { set("Items", itemsList) }
        chest.tag = NBTTagCompound().apply { set("BlockEntityTag", blockEntity) }

        val view = StackView.of(chest)
        val contents = view.containerItems
        assertEquals(1, contents.size)
        assertEquals(Items.EMERALD, contents.single().item)
        assertEquals(12, contents.single().count)
        assertTrue(StackView.of(McItemStack(McItems.STICK, 1)).containerItems.isEmpty())
    }

    /** @agent gemini-4-neon */
    @Test
    fun `reads base potion ids independent of display name on 1_8_8`() {
        val awkward = McItemStack(McItems.POTION, 1, 16).apply {
            tag = NBTTagCompound().apply {
                set("display", NBTTagCompound().apply { setString("Name", "Seltsamer Trank") })
            }
        }
        assertEquals("minecraft:water", StackView.of(McItemStack(McItems.POTION, 1, 0)).potionId)
        assertEquals("minecraft:awkward", StackView.of(awkward).potionId)
        assertEquals("minecraft:thick", StackView.of(McItemStack(McItems.POTION, 1, 32)).potionId)
        assertEquals("minecraft:mundane", StackView.of(McItemStack(McItems.POTION, 1, 64)).potionId)
    }
}
