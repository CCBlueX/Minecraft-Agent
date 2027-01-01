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

package net.ccbluex.agent.skills.market

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.component.ItemLore
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Verifies [PriceParser] against real server tooltip formats: legacy `§x` and hex color codes, currency symbols and
 * suffixes (`K`/`M`/`B`, `coins`, `shards`), labelled fields, delivery ratios, multipliers and dual buy/sell shops.
 *
 * @agent gemini-4-neon
 */
class PriceParserTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `stripFormatting removes legacy section codes, Bungee hex and plugin hex tags`() {
        assertEquals("Diamond Sword", PriceParser.stripFormatting("§x§F§F§A§A§0§0§lDiamond §bSword"))
        assertEquals("Price: $4.5K", PriceParser.stripFormatting("&#55FF55Price: <#FFFFFF>$4.5K"))
        assertEquals("Weapons & Armor", PriceParser.stripFormatting("§eWeapons & Armor"))
    }

    @Test
    fun `parseAmount supports currency symbols, commas, suffixes and coin words`() {
        assertEquals(1_250.0, PriceParser.parseAmount("$1,250"))
        assertEquals(4_500.0, PriceParser.parseAmount("$4.5K"))
        assertEquals(1_250_000.0, PriceParser.parseAmount("$1.25M"))
        assertEquals(2_000_000_000.0, PriceParser.parseAmount("$2B"))
        assertEquals(500.0, PriceParser.parseAmount("500 coins"))
        assertEquals(12_500.0, PriceParser.parseAmount("12.5k"))
        assertEquals(750.0, PriceParser.parseAmount("§x§5§5§F§F§5§5$750 each"))
        assertNull(PriceParser.parseAmount("Expires in 12m 30s"))
        assertNull(PriceParser.parseAmount("Page 2/5"))
    }

    @Test
    fun `parseTooltip reads auction listing fields with Bungee hex, seller and secondary currency`() {
        val stack = tooltipStack(
            item = Items.DRIED_KELP_BLOCK,
            count = 16,
            name = "§x§5§5§F§F§5§5Dried Kelp Bundle",
            lore = listOf(
                "§7• §aPrice: §f$1.2K",
                "§7• §eSeller: §bTraderOne",
                "§7• §7Expires in 14m 20s",
            ),
        )
        val listing = assertNotNull(PriceParser.toListing(stack, "ah-1", ListingSource.AUCTION))
        assertEquals(1_200.0, listing.price, 1e-6)
        assertEquals(16, listing.stack.count)
        assertEquals("TraderOne", listing.seller)
        assertFalse(listing.secondaryCurrency)

        val shardStack = tooltipStack(
            item = Items.TOTEM_OF_UNDYING,
            count = 1,
            name = "§dTotem",
            lore = listOf("§7Price: §d250 shards"),
        )
        val shardListing = assertNotNull(PriceParser.toListing(shardStack, "shard-1", ListingSource.SHOP))
        assertEquals(250.0, shardListing.price, 1e-6)
        assertTrue(shardListing.secondaryCurrency)
    }

    @Test
    fun `toBuyOrder parses unit price, delivered ratio and ignores filled orders`() {
        val activeStack = tooltipStack(
            item = Items.DRIED_KELP_BLOCK,
            count = 1,
            name = "§bBuy Order",
            lore = listOf(
                "§7Each: §a$260",
                "§7Delivered: §e64/128",
                "§7Buyer: §fBuilder42",
            ),
        )
        val order = assertNotNull(PriceParser.toBuyOrder(activeStack, "ord-1"))
        assertEquals(Items.DRIED_KELP_BLOCK, order.item)
        assertEquals(260.0, order.unitPrice, 1e-6)
        assertEquals(64, order.remaining)
        assertEquals("Builder42", order.buyer)

        val filledStack = tooltipStack(
            item = Items.BAMBOO_BLOCK,
            count = 1,
            name = "§7Completed Order",
            lore = listOf("Unit: $120", "Delivered: 128/128"),
        )
        assertNull(PriceParser.toBuyOrder(filledStack, "ord-done"))
    }

    @Test
    fun `dual buy and sell shop tooltip produces separate Listing and SellQuote plus multiplier`() {
        val shopStack = tooltipStack(
            item = Items.BAMBOO_BLOCK,
            count = 1,
            name = "§eBamboo Block",
            lore = listOf(
                "§aBuy Price: §f$140",
                "§eSell: §f$50 each",
                "§bMultiplier: §a2.4x",
            ),
        )
        val parsed = PriceParser.parseTooltip(shopStack)
        assertEquals(140.0, parsed.price)
        assertEquals(50.0, parsed.sellPrice)
        assertEquals(2.4, parsed.multiplier)

        val listing = assertNotNull(PriceParser.toListing(shopStack, "shop-bamboo", ListingSource.SHOP, "Blocks"))
        assertEquals(140.0, listing.price, 1e-6)

        val quote = assertNotNull(PriceParser.toSellQuote(shopStack, "blocks"))
        assertEquals(50.0, quote.unitPrice, 1e-6)
        assertEquals("blocks", quote.category)

        val sellOnly = tooltipStack(
            item = Items.SUGAR_CANE,
            count = 16,
            name = "§aSugar Cane",
            lore = listOf("§eSell: §f$18 each"),
        )
        assertNull(PriceParser.toListing(sellOnly, "sell-only", ListingSource.SHOP))
        assertEquals(18.0, assertNotNull(PriceParser.toSellQuote(sellOnly, "crops")).unitPrice, 1e-6)
    }

    @Test
    fun `quantity and amount labels populate order remaining count`() {
        val stack = tooltipStack(
            item = Items.EMERALD,
            count = 1,
            name = "§aEmerald Order",
            lore = listOf("Unit: 1.5k", "Quantity: 120"),
        )
        val order = assertNotNull(PriceParser.toBuyOrder(stack, "ord-em"))
        assertEquals(1_500.0, order.unitPrice, 1e-6)
        assertEquals(120, order.remaining)
    }

    private fun tooltipStack(item: Item, count: Int, name: String, lore: List<String>): ItemStack {
        val stack = McItemStack(item.toMinecraft(), count)
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name))
        stack.set(DataComponents.LORE, ItemLore(lore.map(Component::literal)))
        return stack.toAgent()
    }
}
