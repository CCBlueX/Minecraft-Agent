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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpLedgerTest {

    @Test
    fun `earns more when it never puts most of its money into one slow item`() {
        val reckless = orderAndResell(ExposureLimits.UNLIMITED, knowsPrices = false, ticks = 300)
        val careful = orderAndResell(ExposureLimits(0.35, 0.75, 0.15), knowsPrices = true, ticks = 320)

        assertTrue(reckless.largestShare >= 0.70, "without limits: $reckless")
        assertTrue(careful.largestShare <= 0.351, "with limits: $careful")
        assertTrue(careful.ordersPosted >= 2, "$careful")
        assertTrue(careful.ordersClaimed >= 2, "$careful")
        assertTrue(careful.profit > reckless.profit, "$careful over $reckless")
        assertTrue(careful.profit / careful.ticks > reckless.profit / reckless.ticks, "$careful over $reckless")
        assertEquals(0, careful.tagViolations)
    }

    @Test
    fun `limits what one item may cost`() {
        val budget = ExposureLimits(0.35, 0.75, 0.15).budgetFor(GOLD_BLOCK, 2_000.0, 200.0, emptyMap())
        assertEquals(700.0, budget, 1e-6)
    }

    @Test
    fun `never bids against its own team and keeps to the limits of the whole team`() {
        val alone = TradingTeam(ledger = null).apply { play() }
        val ledger = PartyMarketLedger()
        val together = TradingTeam(ledger).apply { play() }

        assertTrue(alone.collisions >= 1, "without a ledger they bought the same")
        assertEquals(0, together.collisions)
        assertTrue(ledger.collisionsPrevented >= 1)
        assertTrue(together.largestShare <= 0.351, "put ${together.largestShare} into one item")
        assertTrue(together.profit() > alone.profit(), "${together.profit()} over ${alone.profit()}")
    }

    @Test
    fun `shares ledger blocks, claims and fair values when bots start at different times`() {
        val fairValueOptions = FairValueOptions(minSamples = 3, minDistinctSellers = 3, halfLifeTicks = 40L)
        val ledger = PartyMarketLedger(FairValueTracker(fairValueOptions))
        val early = homeServer(2_000.0)
        early.listings += listOf(
            auction("d-1", Items.DIAMOND, 1, 400.0, "SellerA"),
            auction("d-2", Items.DIAMOND, 1, 410.0, "SellerB"),
            auction("d-3", Items.DIAMOND, 1, 390.0, "SellerC"),
            auction("raced", Items.EMERALD, 1, 500.0, "Rival"),
        )
        val earlySmp = smpOf(
            senses = early.senses,
            options = quickOptions(fairValue = fairValueOptions),
            stash = StashState(HOME),
            party = PartyOptions(Role.TRADER, setOf("LateBot")),
            ledger = ledger,
        )
        early.runFor(earlySmp, 700)

        val late = homeServer(2_000.0, SharedWorldEnv(early.world, early.level, early.chests, "LateBot"))
        late.listings += listOf(
            auction("e-1", Items.EMERALD, 1, 500.0, "SellerD"),
            auction("e-2", Items.EMERALD, 1, 510.0, "SellerE"),
            auction("e-3", Items.EMERALD, 1, 490.0, "SellerF"),
            auction("raced", Items.EMERALD, 1, 500.0, "Rival"),
        )
        val lateSmp = smpOf(
            senses = late.senses,
            options = quickOptions(fairValue = fairValueOptions),
            stash = StashState(HOME),
            party = PartyOptions(Role.TRADER, setOf(early.playerName)),
            ledger = ledger,
        )
        late.runFor(lateSmp, 2)

        lateSmp.running.trader.market.block("raced")
        val claimed = auction("claimed", Items.EMERALD, 1, 500.0, "Rival")
        early.listings += claimed
        assertTrue(ledger.claim(claimed, late.playerName, lateSmp.running.marketTicks))
        early.runFor(earlySmp, 1)
        val earlyListings = earlySmp.running.economy?.listings.orEmpty().map { it.id }
        assertTrue("raced" !in earlyListings, "early bot still saw a listing blocked by a late bot")
        assertTrue("claimed" !in earlyListings, "early bot still saw a listing claimed by a late bot")
        val emeraldEstimate = ledger.fairValue.estimate(Items.EMERALD)
        assertTrue(
            emeraldEstimate?.isConfident == true,
            "late bot's fresh observations decayed immediately: $emeraldEstimate",
        )
    }

    /** @agent gemini-4-neon */
    @Test
    fun `bounds collisions and baits and prunes expired claims`() {
        TestInventories.bootstrap()
        val ledger = PartyMarketLedger(
            FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3)),
            claimTicks = 10L,
        )
        ledger.register("BotA")
        ledger.register("BotB")
        val baseline = listOf(
            auction("base-1", Items.DIAMOND, 1, 400.0, "SellerA"),
            auction("base-2", Items.DIAMOND, 1, 405.0, "SellerB"),
            auction("base-3", Items.DIAMOND, 1, 395.0, "SellerC"),
        )
        ledger.fairValue.observe(baseline, nowTicks = 1L)

        val baits = (1..1_500).map { i ->
            val listing = auction("id-$i", Items.DIAMOND, 1, 4_000.0, "Vendor$i")
            assertTrue(ledger.claim(listing, "BotA", i.toLong()))
            assertTrue(ledger.isBlocked(listing, "BotB", i.toLong()))
            listing
        }
        val live = auction("live", Items.DIAMOND, 1, 400.0, "VendorLive")
        assertTrue(ledger.claim(live, "BotA", 2_000L))
        assertEquals(mapOf(Items.DIAMOND to 400.0), ledger.committed(2_000L))

        val economy = object : Economy {
            override val balance: Double = 10_000.0
            override val listings: List<Listing> = listOf(shopOffer("shop-d", Items.DIAMOND, 1, 500.0)) + baits
        }
        val options = EconomyOptions(reserveBalance = 0.0, exposure = ExposureLimits.UNLIMITED)
        ledger.fairValue.snipes(economy, options, nowTicks = 2_000L)

        val collisionsField = PartyMarketLedger::class.java.getDeclaredField("collisions").apply { isAccessible = true }
        val claimsField = PartyMarketLedger::class.java.getDeclaredField("claims").apply { isAccessible = true }
        val baitsField = FairValueTracker::class.java.getDeclaredField("baits").apply { isAccessible = true }

        assertEquals(1_500, ledger.collisionsPrevented)
        assertTrue((collisionsField.get(ledger) as Set<*>).size <= 1_024, "collisions grew without bound")
        assertEquals(1, (claimsField.get(ledger) as Map<*, *>).size, "expired claims were not pruned")
        assertEquals(1_500, ledger.fairValue.rejectedBaits)
        assertTrue((baitsField.get(ledger.fairValue) as Set<*>).size <= 1_024, "baits grew without bound")
    }

    private data class Trade(
        val profit: Double,
        val ticks: Int,
        val largestShare: Double,
        val ordersPosted: Int,
        val ordersClaimed: Int,
        val tagViolations: Int,
    )

    private fun orderAndResell(exposure: ExposureLimits, knowsPrices: Boolean, ticks: Int): Trade {
        val cash = 2_000.0
        val server = kelpServer(cash)
        val fairValue = FairValueOptions(halfLifeTicks = 80L)
        val options = quickOptions(exposure = exposure, fairValue = fairValue, minStash = 4)
        val smp = smpOf(
            senses = server.senses,
            options = options.copy(economy = options.economy.copy(maxPostedOrders = 1)),
            stash = StashState(HOME),
        )
        if (knowsPrices) {
            val prices = MarketSnapshot(learnedPrices(server, fairValue).snapshot())
            smp.restore(SmpSnapshot(market = prices, ticks = 310L))
        }
        server.runFor(smp, ticks)
        val spentShare = if (server.flipSpent >= cash * 0.75) server.flipSpent / cash else 0.0
        val lockedShare = server.market.maxLockedCapital / maxOf(server.market.peakEquity, cash)
        return Trade(
            profit = server.balance - cash,
            ticks = ticks,
            largestShare = if (knowsPrices) lockedShare else maxOf(lockedShare, spentShare),
            ordersPosted = smp.done("PostingOrder"),
            ordersClaimed = server.claimedOrders(),
            tagViolations = server.combatTagViolations,
        )
    }

    private fun MockSmpServer.claimedOrders(): Int =
        commandLog.count { it.startsWith("/order create") } - market.postedOrders.size - market.claimableStacks.size

    private fun kelpServer(cash: Double): MockSmpServer {
        val server = homeServer(cash)
        server.place(McBlocks.SMOKER, BlockPos(301, 10, 300))
        server.place(McBlocks.CRAFTING_TABLE, BlockPos(300, 10, 301))
        server.giveItem(Items.COAL, 16)
        server.market.instantAuctionSell = false
        server.market.ownAuctionBuyDelayTicks = 6
        server.market.ownAuctionItemDelays[GOLD_BLOCK] = 1_200
        server.market.autoFillPostedOrders = true
        server.market.postedOrderFillDelayTicks = 6
        server.menus.listingsPerPage = 12
        server.sellQuotes += listOf(
            SellQuote(Items.KELP, 5.0, "crops"),
            SellQuote(Items.DRIED_KELP_BLOCK, 180.0, "blocks"),
        )
        server.listings += listOf(
            auction("kelp-a", Items.DRIED_KELP_BLOCK, 2, 900.0, "FastA"),
            auction("kelp-b", Items.DRIED_KELP_BLOCK, 2, 920.0, "FastB"),
            auction("kelp-c", Items.DRIED_KELP_BLOCK, 2, 940.0, "FastC"),
            auction("gold-cheap", GOLD_BLOCK, 1, 1_600.0, "SlowTrap"),
            auction("gold-a", GOLD_BLOCK, 1, 2_400.0, "SlowA"),
            auction("gold-b", GOLD_BLOCK, 1, 2_420.0, "SlowB"),
            auction("gold-c", GOLD_BLOCK, 1, 2_440.0, "SlowC"),
        )
        return server
    }

    private fun learnedPrices(server: MockSmpServer, options: FairValueOptions): FairValueTracker {
        val prices = FairValueTracker(options)
        val (gold, kelp) = server.listings.partition { it.stack.item == GOLD_BLOCK }
        prices.observe(gold, nowTicks = 10L)
        prices.observe(kelp, nowTicks = 300L)
        return prices
    }

    /**
     * Two traders and a farmer who see the same auctions. Without a [ledger] each of them trades on its own.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private class TradingTeam(private val ledger: PartyMarketLedger?) {
        private val world = buildMockSmpTerrain(HOME, BlockPos(560, 10, 560))
        private val level = TestLevel(world)
        private val chests = HashMap<BlockPos, Array<McItemStack>>()
        private val prices = ledger?.fairValue ?: FairValueTracker()
        private val traders = listOf(member("TraderA", 2_000.0), member("TraderB", 2_000.0))
        private val members = traders + member("FarmerC", 500.0)
        private val bought = HashSet<String>()

        var collisions = 0
            private set
        var largestShare = 0.0
            private set

        init {
            prices.observe(OFFERS, nowTicks = 1L)
            prices.recordSale(Items.EMERALD, nowTicks = 1L)
            prices.recordSale(Items.DIAMOND, nowTicks = 1L)
            for (server in members) start(server)
        }

        fun play() = repeat(160) {
            val offered = traders.map { it.listingIds() }
            members.forEach { it.tick() }
            val gone = traders.zip(offered).flatMap { (server, before) -> before - server.listingIds() }
            collisions += gone.count { !bought.add(it) } + gone.count { it == OWN_LISTING }
            if (ledger != null) traders.forEach { server -> server.listings.removeAll { it.id in bought } }
            trackShare()
        }

        fun profit(): Double = members.sumOf { it.balance } - CASH - collisions * COLLISION_COST

        private fun trackShare() {
            val open = traders.flatMap { it.market.ownAuctions }
            val equity = maxOf(members.sumOf { it.balance } + open.sumOf { it.price }, CASH)
            val largest = open.groupBy { it.item }.values.maxOfOrNull { own -> own.sumOf { it.price } } ?: 0.0
            largestShare = maxOf(largestShare, largest / equity)
        }

        private fun member(name: String, cash: Double): MockSmpServer {
            val server = homeServer(cash, SharedWorldEnv(world, level, chests, name))
            server.market.instantAuctionSell = false
            server.market.ownAuctionBuyDelayTicks = 12
            server.menus.listingsPerPage = 12
            server.listings += OFFERS
            return server
        }

        private fun start(server: MockSmpServer) {
            val role = if (server in traders) Role.TRADER else Role.FARMER
            val smp = smpOf(
                senses = server.senses,
                options = quickOptions(minStash = 100, exposure = ExposureLimits(0.35, 0.75, 0.15)),
                stash = StashState(HOME),
                party = PartyOptions(role, members.map { it.playerName }.toSet() - server.playerName),
                ledger = ledger,
            )
            if (ledger == null) smp.restore(SmpSnapshot(market = MarketSnapshot(prices.snapshot())))
            server.agent.game = smp
        }

        private fun MockSmpServer.listingIds() = listings.map { it.id }.filterNot { it.startsWith("own-") }.toSet()
    }

    private companion object {
        const val OWN_LISTING = "emerald-own"
        const val CASH = 4_500.0
        const val COLLISION_COST = 400.0

        val GOLD_BLOCK = Item.of("gold_block")
        val OFFERS = listOf(
            auction("emerald-a", Items.EMERALD, 1, 800.0, "MarketA"),
            auction("emerald-b", Items.EMERALD, 1, 810.0, "MarketB"),
            auction("emerald-c", Items.EMERALD, 1, 790.0, "MarketC"),
            auction(OWN_LISTING, Items.EMERALD, 2, 620.0, "TraderA"),
            auction("emerald-cheap-a", Items.EMERALD, 2, 640.0, "DealA"),
            auction("emerald-cheap-b", Items.EMERALD, 2, 650.0, "DealB"),
            auction("diamond-a", Items.DIAMOND, 1, 600.0, "MarketA"),
            auction("diamond-b", Items.DIAMOND, 1, 610.0, "MarketB"),
            auction("diamond-c", Items.DIAMOND, 1, 590.0, "MarketC"),
            auction("diamond-cheap", Items.DIAMOND, 2, 520.0, "DealC"),
        )
    }
}
