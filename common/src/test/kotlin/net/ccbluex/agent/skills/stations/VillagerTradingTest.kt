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

package net.ccbluex.agent.skills.stations

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.games.smp.HOME
import net.ccbluex.agent.skills.games.smp.MockOffer
import net.ccbluex.agent.skills.games.smp.MockSmpServer
import net.ccbluex.agent.skills.games.smp.MockSmpVillagers
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.auction
import net.ccbluex.agent.skills.games.smp.carried
import net.ccbluex.agent.skills.games.smp.done
import net.ccbluex.agent.skills.games.smp.homeServer
import net.ccbluex.agent.skills.games.smp.quickOptions
import net.ccbluex.agent.skills.games.smp.smpOf
import net.ccbluex.agent.skills.games.smp.spent
import net.ccbluex.agent.skills.games.smp.worn
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class VillagerTradingTest {

    @Test
    fun `turns farm goods into emeralds and those into books and diamond gear`() {
        val server = homeServer(20_000.0)
        populateHall(server)
        repeat(4) { server.giveItem(Items.STICK, 64) }
        repeat(4) { server.giveItem(Items.PAPER, 64) }
        server.giveItem(Item.of("book"), 4)

        val hall = VillagerTrading(maxTradesPerPass = 24, maxEmeraldCost = 24)
        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(hall))
        server.runFor(smp, 220)

        val books = server.carried.filter { it.`is`(Items.ENCHANTED_BOOK) }
        val gear = server.carried + server.worn(EquipmentSlot.CHEST)
        assertTrue(books.any { Enchantment.of("mending") in it.storedEnchantments }, "bought the mending book")
        assertTrue(books.any { Enchantment.of("protection") in it.storedEnchantments }, "bought the protection book")
        assertTrue(books.size >= 2)
        assertTrue(gear.any { it.`is`(Items.DIAMOND_CHESTPLATE) }, "bought the chestplate")
        assertTrue(gear.any { it.`is`(Items.DIAMOND_SWORD) }, "bought the sword")
        assertTrue(smp.done("VillagerTrading") >= 8, "made ${smp.done("VillagerTrading")} trades")
        assertEquals(0.0, server.spent, 1e-6, "left the same goods on the auctions")
    }

    @Test
    fun `does not open a sold out villager again before it restocks`() {
        val server = homeServer(5_000.0)
        server.giveItem(Items.STICK, 64)
        val sticks = stickOffer(maxUses = 1, uses = 1)
        server.villagers.spawnVillager(Vec3(302.5, 10.0, 300.5), listOf(sticks))
        server.villagers.spawnVillager(Vec3(300.5, 10.0, 302.5), listOf(stickOffer(maxUses = 2)))

        val hall = VillagerTrading(maxTradesPerPass = 1, restockBackoffTicks = 1_200)
        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(hall))
        server.runFor(smp, 280)

        assertEquals(2, smp.done("VillagerTrading"), "used up the villager that had stock")
        assertTrue(server.villagers.villagerOpens <= 4, "opened villagers ${server.villagers.villagerOpens} times")
        assertEquals(1, sticks.uses)
    }

    @Test
    fun `buys one book at a time and keeps the emerald reserve`() {
        val server = homeServer(5_000.0)
        val mending = MockSmpVillagers.enchantedBook(server.level, McEnchantments.MENDING to 1)
        server.mcPlayer.inventory.add(mending.copy())
        server.giveItem(Items.EMERALD, 50)
        server.giveItem(Item.of("book"), 4)
        server.villagers.spawnVillager(
            Vec3(302.5, 10.0, 300.5),
            listOf(MockOffer(emeralds(12), McItemStack(Item.of("book").toMinecraft(), 1), mending.copy(), maxUses = 4)),
        )

        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(VillagerTrading()))
        server.runFor(smp, 120)

        assertEquals(2, server.carried.count { it.`is`(Items.ENCHANTED_BOOK) }, "bought past the reserve")
        assertEquals(38, server.carried(Items.EMERALD), "must keep at least 32 emeralds in reserve")
    }

    @Test
    fun `clears payment slots between trades and on close on 1_8`() {
        val server = homeServer(5_000.0)
        server.world.mechanics = Mechanics.V1_8
        val mending = MockSmpVillagers.enchantedBook(server.level, McEnchantments.MENDING to 1)
        server.giveItem(Items.STICK, 48)
        server.giveItem(Item.of("book"), 1)
        server.villagers.spawnVillager(
            Vec3(302.5, 10.0, 300.5),
            listOf(
                MockOffer(McItemStack(Items.STICK.toMinecraft(), 32), result = emeralds(16), maxUses = 1),
                MockOffer(emeralds(12), McItemStack(Item.of("book").toMinecraft(), 1), mending.copy(), maxUses = 1),
            ),
        )

        val smp = smpOf(server.senses, quickOptions(), StashState(HOME), stations = listOf(VillagerTrading()))
        server.runFor(smp, 160)

        assertEquals(0, server.villagers.droppedOnClose, "dropped leftover payment items on close")
        assertTrue(server.carried.any { it.`is`(Items.ENCHANTED_BOOK) }, "second trade failed with full payment slots")
        assertEquals(16, server.carried(Items.STICK), "lost leftover sticks")
        assertEquals(4, server.carried(Items.EMERALD), "lost leftover emeralds")
    }

    private fun stickOffer(maxUses: Int, uses: Int = 0) = MockOffer(
        costA = McItemStack(Items.STICK.toMinecraft(), 16),
        result = McItemStack(Items.EMERALD.toMinecraft(), 2),
        maxUses = maxUses,
        uses = uses,
    )

    private fun populateHall(server: MockSmpServer) {
        val mending = MockSmpVillagers.enchantedBook(server.level, McEnchantments.MENDING to 1)
        val protection = MockSmpVillagers.enchantedBook(server.level, McEnchantments.PROTECTION to 4)
        server.listings += listOf(
            Listing("book-a", mending.copy().toAgent(), 4_500.0, ListingSource.AUCTION, seller = "SellerA"),
            Listing("book-b", protection.copy().toAgent(), 4_000.0, ListingSource.AUCTION, seller = "SellerB"),
            auction("chestplate", Items.DIAMOND_CHESTPLATE, 1, 4_200.0, "SellerC"),
            auction("sword", Items.DIAMOND_SWORD, 1, 3_300.0, "SellerD"),
        )
        server.villagers.spawnVillager(
            Vec3(302.5, 10.0, 300.5),
            listOf(MockOffer(McItemStack(Items.STICK.toMinecraft(), 32), result = emeralds(4))),
        )
        server.villagers.spawnVillager(
            Vec3(300.5, 10.0, 302.5),
            listOf(
                MockOffer(McItemStack(Items.PAPER.toMinecraft(), 24), result = emeralds(4)),
                MockOffer(emeralds(12), McItemStack(Item.of("book").toMinecraft(), 1), mending.copy(), maxUses = 4),
                MockOffer(emeralds(16), McItemStack(Item.of("book").toMinecraft(), 1), protection.copy(), maxUses = 4),
            ),
        )
        server.villagers.spawnVillager(
            Vec3(298.5, 10.0, 300.5),
            listOf(
                MockOffer(emeralds(14), result = one(Items.DIAMOND_CHESTPLATE), maxUses = 4),
                MockOffer(emeralds(10), result = one(Items.DIAMOND_SWORD), maxUses = 4),
            ),
        )
    }

    private fun emeralds(count: Int) = McItemStack(Items.EMERALD.toMinecraft(), count)

    private fun one(item: Item) = McItemStack(item.toMinecraft(), 1)
}
