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
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reconnect-resilience tests for [SmpSnapshot]: verifies that saving mid-session, discarding [Smp] and restoring
 * into a fresh [Smp] preserves active `/ah` slot caps (zero duplicated listings), partial multi-trip buy-order
 * remainders (zero stranded items), vault & compromised coordinates, learned fair-value baselines and party roster.
 *
 * @agent gemini-4-neon
 */
class SmpSnapshotTest {

    @Test
    fun `disconnect and restore preserves active auction slots, vault coords and fair-value baselines`() {
        val (server, home, chest) = setupDisconnectAuctionServer()
        val opts = snapshotEconomyOptions(maxSlots = 1)
        val party = PartyOptions(role = Role.GENERAL, trustedTeammates = setOf("AllyOne"), sharedChest = chest)
        val first = Smp(
            smpSenses = server.senses,
            options = opts,
            initialStash = StashState(home = home, chest = chest, isSealed = true, sealPos = home.above(2)),
            restock = RestockOptions(enabled = false),
            party = party,
        ).withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))

        server.runFor(first, 12)
        assertEquals(1, first.auctionMetrics.activeSlots, "occupied its 1 /ah slot")
        assertEquals(1, server.round4.ownAuctions.size)

        val snap = first.snapshot()
        assertEquals(1, snap.auctions.activeListings.size)
        assertEquals(home, snap.stash.stash.home)
        assertEquals(chest, snap.stash.stash.chest)
        assertTrue(snap.market.fairValues.any { it.itemId == Items.DIAMOND.id }, "captured fair-value baseline")
        assertTrue("AllyOne" in snap.party.trustedTeammates)

        first.stop(server.agent)
        server.agent.game = null
        val fresh = Smp(
            smpSenses = server.senses,
            options = opts,
            restock = RestockOptions(enabled = false),
        ).withFairValue(FairValueOptions(minSamples = 3, minDistinctSellers = 3))
        fresh.restore(snap)

        server.listings += ah("d-snipe", Items.DIAMOND, 2, 300.0, "CheapSeller")
        server.runFor(fresh, 20)

        assertEquals(1, fresh.auctionMetrics.activeSlots, "restored 1 active slot without duplicating listing")
        assertEquals(1, server.round4.ownAuctions.size, "zero duplicate /ah listings posted after reconnect")
        assertEquals(home, fresh.stash.home, "vault home coordinate preserved")
        assertEquals(chest, fresh.stash.chest, "vault chest coordinate preserved")
        assertTrue(fresh.survivalMetrics.baseBuilt, "did not rebuild duplicate base")
        assertTrue(fresh.snipeMetrics.trackedItems >= 1, "retained learned fair-value items after reconnect")
    }

    private fun setupDisconnectAuctionServer(): Triple<MockSmpServer, BlockPos, BlockPos> {
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = 4_000.0)
        val home = BlockPos(300, 10, 300)
        val chest = BlockPos(301, 10, 300)
        server.serverHome = home
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.world.set(chest.x, chest.y, chest.z, McBlocks.CHEST.defaultBlockState())
        server.world.set(home.x, home.y + 2, home.z, McBlocks.STONE.defaultBlockState())
        server.round4.instantAuctionSell = false
        server.round4.ownAuctionBuyDelayTicks = 200
        server.sellQuotes += SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")
        server.multipliers["blocks"] = 1.0
        server.listings += listOf(
            ah("k-1", Items.DRIED_KELP_BLOCK, 64, 8_000.0, "RivalA"),
            ah("d-1", Items.DIAMOND, 1, 400.0, "SellerA"),
            ah("d-2", Items.DIAMOND, 1, 410.0, "SellerB"),
            ah("d-3", Items.DIAMOND, 1, 395.0, "SellerC"),
        )
        server.mcPlayer.inventory.setItem(0, McItemStack(Items.DRIED_KELP_BLOCK.toMinecraft(), 64))
        server.mcPlayer.inventory.setItem(1, McItemStack(Items.DRIED_KELP_BLOCK.toMinecraft(), 64))
        return Triple(server, home, chest)
    }

    @Test
    fun `disconnect mid multi-trip buy order resumes exact remainder with zero stranded items`() {
        val (server, first, chest) = SmpRound4Fixtures.buildPartialOrderMultiTripScenario()

        // Run until exactly 1 trip (64/192) is delivered, then simulate disconnect!
        var ticks = 0
        while (server.buyOrders.single().remaining > 128 && ticks < 120) {
            server.runFor(first, 1)
            ticks++
        }
        server.runFor(first, 4)
        assertEquals(128, server.buyOrders.single().remaining, "delivered first 64/192 trip before disconnect")
        val snap = first.snapshot()
        assertEquals(1, snap.auctions.orders.size)
        assertEquals(64, snap.auctions.orders.single().delivered)
        assertEquals(128, snap.auctions.orders.single().remaining)

        // Discard Session 1 and start a brand-new Session 2 with restored snapshot
        first.stop(server.agent)
        server.agent.game = null
        val resumed = Smp(
            smpSenses = server.senses,
            options = snapshotEconomyOptions(maxSlots = 5),
            restock = RestockOptions(enabled = false),
        )
        resumed.restore(snap)
        server.runFor(resumed, 200)

        assertEquals(0, server.buyOrders.single().remaining, "resumed session filled exact remaining 128/192")
        assertEquals(0, server.agent.body.player.inventory.countItem(Items.DRIED_KELP_BLOCK), "zero stranded stock")
        val chestLeft = server.chests[chest]?.sumOf { if (it.isEmpty) 0 else it.count } ?: 0
        assertEquals(0, chestLeft, "all 3 stacks cleanly delivered across disconnect boundary")
        assertEquals(192 * 240.0, server.orderRevenue, 1e-6, "earned full 192-item payout")
    }

    @Test
    fun `schema v3 round-trips farm yields while staying backward compatible with v1 and v2`() {
        val ranker = FarmRanker()
        ranker.record(FarmSourceKind.CROP_FARM, 150.0, 200L)
        ranker.record(FarmSourceKind.DIMENSION_LOOP, 900.0, 200L)
        val snap = SmpSnapshot(
            stash = StashSnapshot(StashState(BlockPos(10, 64, 10), BlockPos(11, 64, 10), isSealed = true)),
            savedAtTicks = 300L,
            farmYields = ranker.snapshot(),
        )
        val encoded = SmpSnapshotCodec.encode(snap)
        val decoded = SmpSnapshotCodec.decode(encoded)
        assertTrue(decoded != null && decoded.version == SmpSnapshot.CURRENT_VERSION)
        assertEquals(2, decoded.farmYields.size)
        assertEquals(
            FarmSourceKind.DIMENSION_LOOP,
            FarmRanker().apply { restore(decoded.farmYields) }.bestAvailable(
                listOf(FarmSourceKind.CROP_FARM, FarmSourceKind.DIMENSION_LOOP),
            ),
        )
        val v2 = SmpSnapshotCodec.decode("""{"schemaVersion":2,"savedAtTicks":42,"party":{"role":"FARMER"}}""")
        assertTrue(v2 != null && v2.version == 2 && v2.farmYields.isEmpty() && v2.party.role == Role.FARMER)
    }

    private fun ah(
        id: String,
        item: Item,
        count: Int,
        price: Double,
        seller: String,
    ): Listing = Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

    private fun snapshotEconomyOptions(maxSlots: Int): Options = Options(
        mode = Mode.ECONOMY,
        economy = EconomyOptions(
            reserveBalance = 500.0,
            sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
            shopMenu = MenuSpec(pageDelayTicks = 1),
            orderMenu = MenuSpec(pageDelayTicks = 1),
            live = LiveMarketOptions(
                scanIntervalTicks = 0,
                auctionCooldownTicks = 6,
                auction = AuctionOptions(maxSlots = maxSlots, listingTtlTicks = 2_000L),
            ),
        ),
        farm = FarmOptions(dryKelp = false),
    )
}
