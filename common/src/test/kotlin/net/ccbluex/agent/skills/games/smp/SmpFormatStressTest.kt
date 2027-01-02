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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuScanner
import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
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
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpFormatStressTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `reads scaled balances, small capitals, gradients and stacked multipliers off a scoreboard`() {
        val sidebar = listOf(
            "<gradient:#ff6f61:#d92323>ᴇᴄᴏɴᴏᴍʏ ꜱᴍᴘ</gradient>",
            "§7￦ §fᴍᴏɴᴇʏ: §a$1.25ʙ",
            "§7￦ §fꜱʜᴀʀᴅꜱ: §b999.9ᴋ (+12.5ᴋ)",
            "§7￦ §fꜱᴇʟʟ ᴍᴜʟᴛɪᴘʟɪᴇʀ (ʙʟᴏᴄᴋꜱ): §e2.0x (+0.5x)",
            "§7￦ §fᴇᴠᴇɴᴛ ᴍᴜʟᴛɪᴘʟɪᴇʀ: §d1.5x",
            "§7￦ §fᴄʀᴏᴘꜱ ᴍᴜʟᴛɪᴘʟɪᴇʀ: §a1.5x * 2.0x",
        )
        val events = sampleRules.parseBoard(sidebar)
        assertTrue(ServerEvent.BalanceUpdated(1_250_000_000.0) in events, "1.25B balance: $events")
        assertTrue(ServerEvent.SecondaryCurrencyUpdated(999_900.0) in events, "999.9k shards: $events")
        assertTrue(ServerEvent.MultiplierUpdated("blocks", 2.5) in events, "additive 2.5x blocks: $events")
        assertTrue(
            ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 1.5, isBoost = true) in events,
            "event stack 1.5x: $events",
        )
        assertTrue(ServerEvent.MultiplierUpdated("crops", 3.0) in events, "multiplicative 3.0x crops: $events")

        val base = object : Economy {
            override val balance: Double = 0.0
            override fun sellMultiplier(category: String): Double = 1.0
        }
        val server = MockSmpServer()
        val smp = smpOf(server.senses)
        server.runFor(smp, 1)
        val market = assertNotNull(smp.session).trader.market
        assertEquals(events, smp.onScoreboard(sidebar))
        val view = market.view(base)
        assertEquals(1_250_000_000.0, view.balance, 1e-3)
        assertEquals(999_900.0, view.secondaryBalance, 1e-3)
        assertEquals(3.75, view.sellMultiplier("blocks"), 1e-6)
        assertEquals(4.5, view.sellMultiplier("crops"), 1e-6)
    }

    @Test
    fun `reads combat timers and hearts in every form and a sale, an expiry and an alarm in the chat`() {
        val multiLineSidebar = listOf(
            "§c§lʟɪꜰᴇꜱᴛᴇᴀʟ",
            "§7• §fʜᴇᴀʀᴛꜱ:",
            "§c❤ 14",
            "§7• §cᴄᴏᴍʙᴀᴛ ᴛɪᴍᴇʀ:",
            "§f14.5ꜱ",
        )
        val events = sampleRules.parseBoard(multiLineSidebar)
        assertTrue(ServerEvent.HeartsUpdated(14) in events, "hearts: $events")
        assertTrue(ServerEvent.CombatTagUpdated(290) in events, "multi-line combat 14.5s: $events")

        val actionbar = sampleRules.parseBoard(listOf("§c⚔ §eᴄᴏᴍʙᴀᴛ ᴛɪᴍᴇʀ: §c0:15 §c⚔"))
        assertEquals(listOf(ServerEvent.CombatTagUpdated(300)), actionbar)

        val saleChat = sampleRules.parse("§aBuyerOne bought your auction for $999.9k!")
        assertEquals(listOf(ServerEvent.AuctionSold(999_900.0)), saleChat)

        val expiredChat = sampleRules.parse("§eYour listing has expired! Claim it in /ah expired.")
        assertTrue(expiredChat.any { it is ServerEvent.AuctionExpired }, "expired notice: $expiredChat")

        val alert = StatusRules.PlayerChat("Mate", "§cRAID ALERT: IntruderX near 300, 10, 300 - evacuate base")
        assertEquals(1, sampleRules.parseChat(alert).size)
    }

    @Test
    fun `reads listings and orders in small capitals and leaves buttons and expired auctions out`() {
        val expiredStack = tooltipStack(
            Items.DRIED_KELP_BLOCK,
            count = 16,
            hoverName = "§cᴅʀɪᴇᴅ ᴋᴇʟᴘ ʙʟᴏᴄᴋ",
            lore = listOf("§7ꜱᴛᴀᴛᴜꜱ: §cᴇxᴘɪʀᴇᴅ", "§eᴄʟɪᴄᴋ ᴛᴏ ᴄʟᴀɪᴍ"),
        )
        val liveListingStack = tooltipStack(
            Items.BAMBOO_BLOCK,
            count = 32,
            hoverName = "§aʙᴀᴍʙᴏᴏ ʙᴜɴᴅʟᴇ",
            lore = listOf("§7ᴘʀɪᴄᴇ: §a$999.9ᴋ", "§7ꜱᴇʟʟᴇʀ: §fMerchantTwo"),
        )
        val partialOrderStack = tooltipStack(
            Items.SUGAR_CANE,
            count = 1,
            hoverName = "§bᴄᴀɴᴇ ᴏʀᴅᴇʀ",
            lore = listOf("§7ᴘᴇʀ ɪᴛᴇᴍ: §a$1.25ᴋ", "§7ᴅᴇʟɪᴠᴇʀᴇᴅ: §e64/192", "§7ʙᴜʏᴇʀ: §fBulkBuyer"),
        )
        val navNext = tooltipStack(Items.ARROW, 1, hoverName = "§eɴᴇxᴛ ᴘᴀɢᴇ")
        val claimBtn = tooltipStack(Items.CHEST, 1, hoverName = "§6ᴇxᴘɪʀᴇᴅ ɪᴛᴇᴍꜱ")

        val menu = simpleMenu(
            listOf(
                slot(0, expiredStack),
                slot(1, liveListingStack),
                slot(2, partialOrderStack),
                slot(25, claimBtn),
                slot(26, navNext),
            ),
        )
        val listings = MenuScanner().listings(menu, ListingSource.AUCTION)
        assertTrue(
            listings.any { it.stack.`is`(Items.BAMBOO_BLOCK) && it.price == 999_900.0 && it.seller == "MerchantTwo" },
            "parsed small-caps 999.9k listing: $listings",
        )
        assertFalse(listings.any { it.stack.`is`(Items.ARROW) || it.stack.`is`(Items.CHEST) }, "filtered nav chrome")

        val orders = MenuScanner().buyOrders(menu)
        val order = assertNotNull(orders.firstOrNull { it.item == Items.SUGAR_CANE })
        assertEquals(1250.0, order.unitPrice, 1e-6)
        assertEquals(128, order.remaining)
        assertEquals("BulkBuyer", order.buyer)

        assertFalse(listings.any { it.stack.`is`(Items.DRIED_KELP_BLOCK) }, "an expired auction is not for sale")
        assertEquals(2_500_000_000_000.0, PriceParser.DEFAULT.parseAmount("$2.5T"))
    }

    @Test
    fun `accepts only a teammate's teleport, in time, outside of fights and without loot`() {
        val server = MockSmpServer(mode = Mode.COOP)
        val party = PartyOptions(role = Role.WATCHER, trustedTeammates = setOf("TrustedAlly"), tpaExpiryTicks = 200L)
        val smp = smpOf(server.senses, Options(mode = Mode.COOP), party = party)
        server.runFor(smp, 1)
        val team = assertNotNull(smp.session).team
        val trusted = ServerEvent.TpaOffer("TrustedAlly", isHere = true)

        assertFalse(team.isWelcome(ServerEvent.TpaOffer("RandomTrapper", isHere = true)))
        assertTrue(team.isWelcome(trusted))

        server.combatTagTicks = 80
        assertFalse(team.isWelcome(trusted))
        server.combatTagTicks = 0
        assertTrue(team.isWelcome(trusted))

        server.giveItem(Items.DIAMOND, 16)
        assertFalse(team.isWelcome(trusted))
    }

    @Test
    fun `a teleport request runs out`() {
        val answers = mapOf(1L to Stat.TELEPORT_REQUESTS_EXPIRED, 200L to Stat.TELEPORT_REQUESTS_ACCEPTED)
        for ((expiryTicks, answer) in answers) {
            val server = MockSmpServer(mode = Mode.COOP)
            val party = PartyOptions(trustedTeammates = setOf("TrustedAlly"), tpaExpiryTicks = expiryTicks)
            val smp = smpOf(server.senses, Options(mode = Mode.COOP), party = party)
            server.runFor(smp, 1)
            smp.onServerEvent(ServerEvent.TpaOffer("TrustedAlly", isHere = true))
            server.runFor(smp, 1)
            assertEquals(1, smp.count(answer), "after $expiryTicks ticks")
        }
    }

    private fun tooltipStack(
        item: Item,
        count: Int,
        hoverName: String,
        lore: List<String> = emptyList(),
    ): ItemStack = McItemStack(item.toMinecraft(), count).apply {
        set(DataComponents.CUSTOM_NAME, Component.literal(hoverName))
        if (lore.isNotEmpty()) set(DataComponents.LORE, ItemLore(lore.map(Component::literal)))
    }.toAgent()

    private fun slot(index: Int, stack: ItemStack): Slot = object : Slot {
        override val index: Int = index
        override val item: ItemStack = stack
        override val isPlayerInventory: Boolean = false
        override val containerSlot: Int = index
    }

    private fun simpleMenu(slots: List<Slot>): ContainerMenu = object : ContainerMenu {
        override val slots: List<Slot> = slots
        override val carried: ItemStack = ItemStack.EMPTY
    }
}
