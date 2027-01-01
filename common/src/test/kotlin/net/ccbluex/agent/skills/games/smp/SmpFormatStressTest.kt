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
 * Multi-profile format stress suite covering authentic Economy, Lifesteal and Co-op SMP scoreboard, actionbar, chat
 * and chest-menu tooltip variations: abbreviated scales (`1.25B`, `999.9k`, `2.5T`), Unicode small-caps & MiniMessage
 * gradients, stacked multipliers, multi-line combat timers, expired AH claim menus and strict TPA security matrices.
 *
 * @agent gemini-4-neon
 */
class SmpFormatStressTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `economy profile handles abbreviated balances, small caps, MiniMessage tags and stacked multipliers`() {
        val sidebar = listOf(
            "<gradient:#ff6f61:#d92323>ᴇᴄᴏɴᴏᴍʏ ꜱᴍᴘ</gradient>",
            "§7￦ §fᴍᴏɴᴇʏ: §a$1.25ʙ",
            "§7￦ §fꜱʜᴀʀᴅꜱ: §b999.9ᴋ (+12.5ᴋ)",
            "§7￦ §fꜱᴇʟʟ ᴍᴜʟᴛɪᴘʟɪᴇʀ (ʙʟᴏᴄᴋꜱ): §e2.0x (+0.5x)",
            "§7￦ §fᴇᴠᴇɴᴛ ᴍᴜʟᴛɪᴘʟɪᴇʀ: §d1.5x",
            "§7￦ §fᴄʀᴏᴘꜱ ᴍᴜʟᴛɪᴘʟɪᴇʀ: §a1.5x * 2.0x",
        )
        val events = StatusParser.parseAll(sidebar)
        assertTrue(ServerEvent.BalanceUpdated(1_250_000_000.0) in events, "1.25B balance: $events")
        assertTrue(ServerEvent.SecondaryCurrencyUpdated(999_900.0) in events, "999.9k shards: $events")
        assertTrue(ServerEvent.MultiplierUpdated("blocks", 2.5) in events, "additive 2.5x blocks: $events")
        assertTrue(ServerEvent.MultiplierUpdated("event", 1.5) in events, "event stack 1.5x: $events")
        assertTrue(ServerEvent.MultiplierUpdated("crops", 3.0) in events, "multiplicative 3.0x crops: $events")

        val base = object : Economy {
            override val balance: Double = 0.0
            override fun sellMultiplier(category: String): Double = 1.0
        }
        val cache = MarketCache()
        for (event in events) cache.applyEvent(event, nowTicks = 10L)
        val view = cache.view(base, nowTicks = 11L)
        assertEquals(1_250_000_000.0, view.balance, 1e-3)
        assertEquals(999_900.0, view.secondaryBalance, 1e-3)
        assertEquals(3.75, view.sellMultiplier("blocks"), 1e-6)
        assertEquals(4.5, view.sellMultiplier("crops"), 1e-6)
    }

    @Test
    fun `lifesteal profile parses multi-line combat timers, mm-ss timers, unicode actionbar and hearts`() {
        val multiLineSidebar = listOf(
            "§c§lʟɪꜰᴇꜱᴛᴇᴀʟ",
            "§7• §fʜᴇᴀʀᴛꜱ:",
            "§c❤ 14",
            "§7• §cᴄᴏᴍʙᴀᴛ ᴛɪᴍᴇʀ:",
            "§f14.5ꜱ",
        )
        val events = StatusParser.parseAll(multiLineSidebar)
        assertTrue(ServerEvent.HeartsUpdated(14) in events, "hearts: $events")
        assertTrue(ServerEvent.CombatTagUpdated(290) in events, "multi-line combat 14.5s: $events")

        val actionbar = StatusParser.parseLine("§c⚔ §eᴄᴏᴍʙᴀᴛ ᴛɪᴍᴇʀ: §c0:15 §c⚔")
        assertEquals(listOf(ServerEvent.CombatTagUpdated(300)), actionbar)

        val saleChat = StatusParser.parseLine("§aBuyerOne bought your auction for $999.9k!")
        assertEquals(listOf(ServerEvent.SaleCompleted(999_900.0, "auction")), saleChat)

        val expiredChat = StatusParser.parseLine("§eYour listing has expired! Claim it in /ah expired.")
        assertTrue(expiredChat.any { it is ServerEvent.AuctionExpired }, "expired notice: $expiredChat")

        val alertChat = StatusParser.parseLine("§c[Team] RAID ALERT: IntruderX near 300, 10, 300 - evacuate base")
        assertTrue(alertChat.any { it is ServerEvent.TeamAlert }, "team alert: $alertChat")
    }

    @Test
    fun `menu scanner filters small-caps chrome and classifies expired auction claim slots`() {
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
        val listings = MenuScanner.readListings(menu, ListingSource.AUCTION)
        assertTrue(
            listings.any { it.stack.`is`(Items.BAMBOO_BLOCK) && it.price == 999_900.0 && it.seller == "MerchantTwo" },
            "parsed small-caps 999.9k listing: $listings",
        )
        assertFalse(listings.any { it.stack.`is`(Items.ARROW) || it.stack.`is`(Items.CHEST) }, "filtered nav chrome")

        val orders = MenuScanner.readBuyOrders(menu)
        val order = assertNotNull(orders.firstOrNull { it.item == Items.SUGAR_CANE })
        assertEquals(1250.0, order.unitPrice, 1e-6)
        assertEquals(128, order.remaining)
        assertEquals("BulkBuyer", order.buyer)

        val expiredSlots = MenuScanner.readExpiredSlots(menu)
        assertEquals(listOf(0), expiredSlots.map { it.index })
        assertEquals(2_500_000_000_000.0, PriceParser.parseAmount("$2.5T"))
    }

    @Test
    fun `party TPA guard enforces allowlist, combat-tag, unbanked-loot and expiry matrix`() {
        val server = MockSmpServer(mode = Mode.COOP)
        val party = PartyOptions(role = Role.WATCHER, trustedTeammates = setOf("TrustedAlly"), tpaExpiryTicks = 200L)
        val untrusted = ServerEvent.TpaOffer("RandomTrapper", isHere = true)
        val trusted = ServerEvent.TpaOffer("TrustedAlly", isHere = true)
        fun eval(offer: ServerEvent.TpaOffer, nowTicks: Long = 20L): TpaVerdict = Party.evaluateTpaOffer(
            offer = offer,
            receivedAtTick = 10L,
            nowTicks = nowTicks,
            agent = server.agent,
            senses = server.senses,
            mode = Mode.COOP,
            options = party,
        )

        assertEquals(TpaVerdict.DENY_UNTRUSTED, eval(untrusted))
        assertEquals(TpaVerdict.ACCEPT, eval(trusted))
        assertEquals(TpaVerdict.EXPIRED, eval(trusted, nowTicks = 220L))

        server.combatTagTicks = 80
        assertEquals(TpaVerdict.DENY_COMBAT_TAGGED, eval(trusted))
        server.combatTagTicks = 0

        server.giveItem(Items.DIAMOND, 16)
        assertEquals(TpaVerdict.DENY_UNBANKED_LOOT, eval(trusted))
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
