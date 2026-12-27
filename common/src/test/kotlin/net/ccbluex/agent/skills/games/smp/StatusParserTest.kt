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
import kotlin.test.assertTrue

/**
 * Verifies [StatusParser] across scoreboard, actionbar and chat patterns, custom host [StatusRules], and live
 * [MarketCache] invalidation and multiplier feedback.
 *
 * @agent gemini-4-neon
 */
class StatusParserTest {

    @BeforeTest
    fun bootstrap() {
        TestInventories.bootstrap()
    }

    @Test
    fun `parses economy balances, shards, category multipliers, sales and unavailable listings`() {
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
        val events = StatusParser.parseAll(lines)
        assertTrue(ServerEvent.BalanceUpdated(1_200_000.0) in events, "balance parsed: $events")
        assertTrue(ServerEvent.SecondaryCurrencyUpdated(450.0) in events, "shards parsed: $events")
        assertTrue(ServerEvent.MultiplierUpdated("blocks", 2.8) in events, "blocks multiplier: $events")
        assertTrue(ServerEvent.MultiplierUpdated("all", 1.5) in events, "global multiplier: $events")
        assertTrue(ServerEvent.SaleCompleted(866.0, "auction") in events, "auction sale: $events")
        assertTrue(ServerEvent.SaleCompleted(4160.0, "order") in events, "order sale: $events")
        assertTrue(events.any { it is ServerEvent.ListingUnavailable }, "listing unavailable: $events")
        assertTrue(events.any { it is ServerEvent.CommandRejected }, "command rejected: $events")
    }

    @Test
    fun `parses combat tags, tag expiry, teleport cancellation, hearts and TPA offers without false positives`() {
        val tagEvents = StatusParser.parseLine("§cCombat: §f14s")
        assertEquals(listOf(ServerEvent.CombatTagUpdated(280)), tagEvents)

        val clearedEvents = StatusParser.parseLine("§aYou are no longer in combat!")
        assertEquals(listOf(ServerEvent.CombatTagUpdated(0)), clearedEvents)

        val tpCancelled = StatusParser.parseLine("§cTeleportation cancelled! You moved.")
        assertEquals(1, tpCancelled.size)
        assertIs<ServerEvent.TeleportCancelled>(tpCancelled.single())

        val hearts = StatusParser.parseLine("§cHearts: §f12/20")
        assertEquals(listOf(ServerEvent.HeartsUpdated(12)), hearts)

        val tpa = StatusParser.parseLine("§eAllyPlayer has requested to teleport to you.")
        assertEquals(listOf(ServerEvent.TpaOffer("AllyPlayer", isHere = false)), tpa)

        val tpaHere = StatusParser.parseLine("§cTrapHost has requested that you teleport to them.")
        assertEquals(listOf(ServerEvent.TpaOffer("TrapHost", isHere = true)), tpaHere)
    }

    @Test
    fun `supports custom host-supplied StatusRules patterns`() {
        val custom = StatusRules(
            economy = EconomyStatusRules(
                balancePatterns = listOf(Regex("""(?i)vault\s*=\s*(.+)""")),
                listingUnavailableKeywords = listOf("sniped by another player"),
            ),
            survival = SurvivalStatusRules(
                heartsPatterns = listOf(Regex("""(?i)lives:\s*([0-9]+)""")),
            ),
        )
        assertEquals(
            listOf(ServerEvent.BalanceUpdated(25_000.0)),
            StatusParser.parseLine("Vault = $25K", custom),
        )
        assertTrue(
            StatusParser.parseLine("Item was sniped by another player!", custom)
                .any { it is ServerEvent.ListingUnavailable },
        )
        assertEquals(
            listOf(ServerEvent.HeartsUpdated(7)),
            StatusParser.parseLine("Lives: 7", custom),
        )
    }

    @Test
    fun `MarketCache invalidates raced listings and updates category multipliers immediately`() {
        val raced = Listing("ah-raced", TestInventories.stack(Items.DRIED_KELP_BLOCK, 16), 900.0, ListingSource.AUCTION)
        val backup = Listing("ah-next", TestInventories.stack(Items.BAMBOO_BLOCK, 16), 800.0, ListingSource.AUCTION)
        val base = object : Economy {
            override val balance: Double = 2000.0
            override fun sellMultiplier(category: String): Double = 1.0
            override val listings: List<Listing> = listOf(raced, backup)
            override val buyOrders: List<BuyOrder> = listOf(BuyOrder("ord-1", Items.BAMBOO_BLOCK, 150.0, 32))
            override val sellQuotes: List<SellQuote> = listOf(SellQuote(Items.DRIED_KELP_BLOCK, 100.0, "blocks"))
        }
        val cache = MarketCache()
        cache.recordAttemptedListing(raced)
        cache.applyEvent(ServerEvent.ListingUnavailable("Listing already sold!"), nowTicks = 10L)
        cache.applyEvent(ServerEvent.MultiplierUpdated("blocks", 2.8), nowTicks = 10L)
        cache.applyEvent(ServerEvent.BalanceUpdated(5_500.0), nowTicks = 10L)

        val live = cache.view(base, nowTicks = 11L)
        assertEquals(listOf("ah-next"), live.listings.map { it.id })
        assertEquals(2.8, live.sellMultiplier("blocks"), 1e-6)
        assertEquals(1.0, live.sellMultiplier("crops"), 1e-6)
        assertEquals(5_500.0, live.balance, 1e-6)
        assertEquals(1, cache.listingsInvalidated)
        assertEquals(1, cache.multiplierShifts)
    }
}
