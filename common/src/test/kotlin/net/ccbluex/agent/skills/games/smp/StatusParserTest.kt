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

import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.item.Items
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class StatusParserTest {

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    @Test
    fun `reads balances, multipliers, sales and refusals`() {
        val lines = listOf(
            "§x§5§5§F§F§5§5• Balance: §f$1.2M",
            "§dShards: §f450",
            "§bSell Multiplier (blocks): §a2.8x",
            "§eSell Multiplier: §a1.5x",
            "§aYou received $866 from Auction!",
            "§aOrder filled! You earned $4,160",
            "§cListing already sold!",
            "§cYou cannot use that command while in combat!",
        )
        val events = sampleRules.parseBoard(lines)
        assertTrue(ServerEvent.BalanceUpdated(1_200_000.0) in events, "balance parsed: $events")
        assertTrue(ServerEvent.SecondaryCurrencyUpdated(450.0) in events, "shards parsed: $events")
        assertTrue(ServerEvent.MultiplierUpdated("blocks", 2.8) in events, "blocks multiplier: $events")
        assertTrue(ServerEvent.MultiplierUpdated("all", 1.5) in events, "global multiplier: $events")
        assertTrue(ServerEvent.AuctionSold(866.0) in events, "auction sale: $events")
        assertTrue(ServerEvent.SaleCompleted(4160.0) in events, "order sale: $events")
        assertTrue(events.any { it is ServerEvent.ListingUnavailable }, "listing unavailable: $events")
        assertTrue(events.any { it is ServerEvent.CommandRejected }, "command rejected: $events")
    }

    @Test
    fun `reads combat tags, hearts and teleports as nothing else`() {
        val tagEvents = sampleRules.parse("§cCombat: §f14s")
        assertEquals(listOf(ServerEvent.CombatTagUpdated(280)), tagEvents)

        val clearedEvents = sampleRules.parse("§aYou are no longer in combat!")
        assertEquals(listOf(ServerEvent.CombatTagUpdated(0)), clearedEvents)

        val tpCancelled = sampleRules.parse("§cTeleportation cancelled! You moved.")
        assertEquals(1, tpCancelled.size)
        assertIs<ServerEvent.TeleportCancelled>(tpCancelled.single())

        val hearts = sampleRules.parse("§cHearts: §f12/20")
        assertEquals(listOf(ServerEvent.HeartsUpdated(12)), hearts)

        val tpa = sampleRules.parse("§eAllyPlayer has requested to teleport to you.")
        assertEquals(listOf(ServerEvent.TpaOffer("AllyPlayer", isHere = false)), tpa)

        val tpaHere = sampleRules.parse("§cTrapHost has requested that you teleport to them.")
        assertEquals(listOf(ServerEvent.TpaOffer("TrapHost", isHere = true)), tpaHere)
    }

    @Test
    fun `tells an auction from any other sale`() {
        val lines = mapOf(
            "You received $866 from Auction!" to ServerEvent.AuctionSold(866.0),
            "Steve bought your listing of 16x Kelp for $1.2K!" to ServerEvent.AuctionSold(1_200.0),
            "Sold 16x Kelp on the auction house for $500" to ServerEvent.AuctionSold(500.0),
            "You received $866 from orders!" to ServerEvent.SaleCompleted(866.0),
            "You earned $20" to ServerEvent.SaleCompleted(20.0),
            "You sold 64x Bamboo for $320!" to ServerEvent.SaleCompleted(320.0),
            "Order filled! You earned $4,160" to ServerEvent.SaleCompleted(4_160.0),
        )
        for ((line, event) in lines) assertEquals(listOf<ServerEvent>(event), sampleRules.parse(line), line)
    }

    @Test
    fun `tells boosts from multipliers of a category and of everything`() {
        val lines = mapOf(
            "Multiplier (blocks): 2x" to ServerEvent.MultiplierUpdated("blocks", 2.0),
            "Crops Multiplier: 2x" to ServerEvent.MultiplierUpdated("crops", 2.0),
            "Booster Multiplier: 2x" to ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 2.0, isBoost = true),
            "Multiplier (event): 2x" to ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 2.0, isBoost = true),
            "Multiplier: 2x" to ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 2.0),
            "Sell Multiplier: 2x" to ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 2.0),
            "Global Multiplier: 2x" to ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 2.0),
            "Multiplier (rank): 2x" to ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 2.0),
            "Personal Sell Multiplier: 2x" to ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 2.0),
        )
        for ((line, event) in lines) assertEquals(listOf<ServerEvent>(event), sampleRules.parse(line), line)
    }

    @Test
    fun `understands nothing without rules`() {
        val lines = listOf(
            "Balance: $1.2M",
            "Shards: 450",
            "Sell Multiplier (blocks): 2.8x",
            "Event Multiplier: 1.5x",
            "Combat: 14s",
            "You are no longer in combat!",
            "You cannot use that command while in combat!",
            "Listing already sold!",
            "You sold 64x Bamboo for $320!",
            "You received $866 from Auction!",
            "Your auction expired",
            "Your buy order for 64 kelp was filled!",
            "Teleportation cancelled! You moved.",
            "Hearts: 12/20",
            "Mate has requested to teleport to you.",
            "Mate has requested that you teleport to them.",
        )
        val said = lines.map { sampleRules.parse(it).map { event -> event::class } }
        assertTrue(said.all { it.isNotEmpty() }, "$said")
        for (line in lines) assertEquals(emptyList(), StatusRules().parse(line), line)
        assertEquals(emptyList(), StatusRules().parseBoard(lines))
        assertEquals(null, StatusRules().chatIn("<Mate> incoming raid"))
        assertEquals(emptyList(), StatusRules().parseChat(StatusRules.PlayerChat("Mate", "incoming raid")))
    }

    @Test
    fun `understands the phrases a host adds`() {
        val custom = StatusRules()
            .with(StatusKind.BALANCE, """vault\s*=\s*(?<value>.+)""")
            .with(StatusKind.LISTING_UNAVAILABLE, "item was sniped by another player")
            .with(StatusKind.HEARTS, """lives:\s*(?<value>[0-9]+)""")
        assertEquals(
            listOf(ServerEvent.BalanceUpdated(25_000.0)),
            custom.parse("Vault = $25K"),
        )
        assertTrue(
            custom.parse("Item was sniped by another player!")
                .any { it is ServerEvent.ListingUnavailable },
        )
        assertEquals(
            listOf(ServerEvent.HeartsUpdated(7)),
            custom.parse("Lives: 7"),
        )
    }

    @Test
    fun `forgets a listing that is gone and sells at the new multiplier at once`() {
        val raced = Listing("ah-raced", TestInventories.stack(Items.DRIED_KELP_BLOCK, 16), 900.0, ListingSource.AUCTION)
        val backup = Listing("ah-next", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 800.0, ListingSource.AUCTION)
        val base = object : Economy {
            override val balance: Double = 2000.0
            override fun sellMultiplier(category: String): Double = 1.0
            override val listings: List<Listing> = listOf(raced, backup)
            override val buyOrders: List<BuyOrder> = listOf(BuyOrder("ord-1", Items.BAMBOO_BLOCK, 150.0, 32))
            override val sellQuotes: List<SellQuote> = listOf(SellQuote(Items.DRIED_KELP_BLOCK, 100.0, "blocks"))
        }
        val server = MockSmpServer()
        val smp = smpOf(server.senses)
        server.runFor(smp, 1)
        val cache = assertNotNull(smp.session).trader.market
        val shiftsBefore = cache.multiplierShifts
        cache.attempt(raced.id)
        smp.onServerMessage("Listing already sold!")
        smp.onServerMessage("Sell Multiplier (blocks): 2.8x")
        smp.onServerMessage("Balance: $5,500")

        val live = cache.view(base)
        assertEquals(listOf("ah-next"), live.listings.map { it.id })
        assertEquals(2.8, live.sellMultiplier("blocks"), 1e-6)
        assertEquals(1.0, live.sellMultiplier("crops"), 1e-6)
        assertEquals(5_500.0, live.balance, 1e-6)
        assertEquals(1, cache.invalidated)
        assertEquals(1, cache.multiplierShifts - shiftsBefore)
    }

    @Test
    fun `applies a category boost only to its own category`() {
        val base = object : Economy {
            override val balance: Double = 1000.0
            override fun sellMultiplier(category: String): Double = 1.0
        }
        val server = MockSmpServer()
        val smp = smpOf(server.senses)
        server.runFor(smp, 1)
        smp.onServerEvent(ServerEvent.MultiplierUpdated("blocks", 2.0, isBoost = true))
        smp.onServerEvent(ServerEvent.MultiplierUpdated(ServerEvent.ALL_CATEGORIES, 1.5, isBoost = true))

        val live = assertNotNull(smp.session).trader.market.view(base)
        assertEquals(3.0, live.sellMultiplier("blocks"), 1e-6)
        assertEquals(1.5, live.sellMultiplier("crops"), 1e-6)
        assertEquals(1.5, live.sellMultiplier(ServerEvent.ALL_CATEGORIES), 1e-6)
    }
}
