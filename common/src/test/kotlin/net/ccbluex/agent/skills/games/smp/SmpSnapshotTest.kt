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
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpSnapshotTest {

    @TempDir
    private lateinit var dir: File

    @Test
    fun `knows its auctions, its base and fair prices after a restart`() {
        val chest = BlockPos(301, 10, 300)
        val server = auctionServer(chest)
        val options = quickOptions(reserve = 500.0, minStash = 4)
        val oneSlot = options.copy(economy = options.economy.copy(auctionSlots = 1, listingTtlTicks = 2_000L))
        val first = smpOf(server.senses, oneSlot, StashState(HOME, chest, isSealed = true, sealPos = HOME.above(2)))
        server.runFor(first, 12)
        assertEquals(1, first.auctions.auctions.size)
        assertEquals(1, server.market.ownAuctions.size)
        first.stop(server.agent)

        val second = smpOf(server.senses, oneSlot)
        second.restore(reloaded(first))
        server.listings += auction("diamond-cheap", Items.DIAMOND, 2, 300.0, "CheapSeller")
        server.runFor(second, 20)

        assertEquals(1, second.auctions.auctions.size, "still has its auction")
        assertEquals(1, server.market.ownAuctions.size, "did not list it again")
        assertEquals(HOME, second.running.stash.home)
        assertEquals(chest, second.running.stash.chest)
        assertTrue(second.running.bases.isBuilt, "builds no second base")
        assertTrue(assertNotNull(second.running.trader.fairValue.estimate(Items.DIAMOND)).isConfident)
    }

    @Test
    fun `delivers the rest of a large order after a restart`() {
        val (server, first, chest) = largeOrderScene()
        var ticks = 0
        while (server.buyOrders.single().remaining > 128 && ticks++ < 120) server.runFor(first, 1)
        server.runFor(first, 4)
        assertEquals(128, server.buyOrders.single().remaining, "delivered the first stack")
        assertEquals(mapOf("bulk" to 128), first.auctions.snapshot().owed)
        first.stop(server.agent)

        val second = smpOf(server.senses, quickOptions(reserve = 500.0, minStash = 4))
        second.restore(reloaded(first))
        server.runFor(second, 200)

        assertEquals(0, server.buyOrders.single().remaining)
        assertEquals(0, server.carried(Items.DRIED_KELP_BLOCK), "carries nothing of it")
        assertEquals(0, server.storedIn(chest), "left nothing behind")
        assertEquals(192 * 240.0, server.orderRevenue, 1e-6)
    }

    @Test
    fun `knows after a restart what each farm brought in`() {
        val ranker = FarmRanker()
        ranker.record(FarmSource.CROPS, 150.0, 200L)
        ranker.record(FarmSource.DIMENSION, 1_800.0, 200L)
        val server = homeServer()
        val smp = smpOf(server.senses, quickOptions())
        smp.restore(SmpSnapshot(farmYields = ranker.snapshot()))

        val yields = reloaded(smp).farmYields
        assertEquals(ranker.snapshot(), yields)
        assertTrue(yields.getValue(FarmSource.DIMENSION).perMinute > yields.getValue(FarmSource.CROPS).perMinute * 10)
        val restored = FarmRanker().apply { restore(yields) }
        assertEquals(FarmSource.DIMENSION, restored.best(listOf(FarmSource.CROPS, FarmSource.DIMENSION)))
    }

    @Test
    fun `saves after a sale, on a new dimension, now and then and when it stops`() {
        val file = snapshotFile(File(dir, "bot.json"))
        val server = homeServer(2_000.0)
        server.sellQuotes += SellQuote(Items.BAMBOO, 20.0, "crops")
        server.giveItem(Items.BAMBOO, 16)
        val options = quickOptions(minStash = 4)
        val smp = smpOf(server.senses, options.copy(saveIntervalTicks = 200), StashState(HOME), file = file)

        server.runFor(smp, 40)
        assertTrue(server.totalEarned > 0.0)
        val afterSale = assertNotNull(file.load().join()).ticks
        assertTrue(afterSale in 1L..40L, "saved at $afterSale")

        server.dimensionId = Level.NETHER
        server.runFor(smp, 1)
        assertEquals(41L, file.load().join()?.ticks)

        server.runFor(smp, 220)
        val later = assertNotNull(file.load().join()).ticks
        assertTrue(later >= 241L, "saved at $later")

        smp.stop(server.agent)
        assertEquals(261L, file.load().join()?.ticks)
    }

    @Test
    fun `plays on from the backup when its file is cut off and writes a whole one again`() {
        val file = File(dir, "bot.json")
        val server = homeServer(2_000.0)
        val stash = StashState(HOME, BlockPos(301, 10, 300), isSealed = true, stashedItems = 8)
        val options = quickOptions(minStash = 4).copy(saveIntervalTicks = 10)
        val first = smpOf(server.senses, options, stash, file = snapshotFile(file))
        server.runFor(first, 40)
        first.stop(server.agent)
        snapshotFile(file).flush()
        assertTrue(snapshotFile(file).backup.isFile)
        file.writeText(file.readText().take(40))

        val second = smpOf(server.senses, options, file = snapshotFile(file))
        server.runFor(second, 1)
        assertEquals(stash, second.snapshot()?.bases?.stashes?.get(Level.OVERWORLD))
        server.runFor(second, 20)
        second.stop(server.agent)
        snapshotFile(file).flush()
        val copy = file.copyTo(File(dir, "copy.json"))
        assertNotNull(snapshotFile(copy).load().join(), "the file itself is whole again")
    }

    @Test
    fun `reads the ledger of a team from its backup`() {
        val file = File(dir, "ledger.json")
        val ledger = PartyMarketLedger()
        ledger.register("TraderA")
        ledger.register("TraderB")
        val offers = listOf(
            auction("diamond-a", Items.DIAMOND, 1, 400.0, "SellerA"),
            auction("diamond-b", Items.DIAMOND, 1, 410.0, "SellerB"),
            auction("diamond-c", Items.DIAMOND, 1, 390.0, "SellerC"),
        )
        ledger.fairValue.observe(offers, nowTicks = 100L)
        assertTrue(ledger.claim(offers.first(), "TraderA", 100L))
        assertFalse(ledger.claim(offers.first(), "TraderB", 105L))
        assertEquals(1, ledger.collisionsPrevented)
        repeat(2) {
            ledgerFile(file).save(ledger.snapshot())
            ledgerFile(file).flush()
        }
        file.writeText("{cut off")

        val restored = PartyMarketLedger()
        restored.restore(assertNotNull(ledgerFile(file).load().join()))
        assertTrue(restored.isMember("TraderA") && restored.isMember("TraderB"))
        assertEquals(ledger.fairValue.estimate(Items.DIAMOND), restored.fairValue.estimate(Items.DIAMOND))
        assertNotNull(restored.fairValue.estimate(Items.DIAMOND))
    }

    /**
     * What [smp] knows, written to a file and read again.
     */
    private fun reloaded(smp: Smp): SmpSnapshot {
        val file = snapshotFile(File(dir, "reloaded.json"))
        file.save(assertNotNull(smp.snapshot()))
        return assertNotNull(file.load().join())
    }

    private fun auctionServer(chest: BlockPos): MockSmpServer {
        val server = homeServer(4_000.0)
        server.placeChest(chest)
        server.place(McBlocks.STONE, HOME.above(2))
        server.market.instantAuctionSell = false
        server.market.ownAuctionBuyDelayTicks = 200
        server.sellQuotes += SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")
        server.multipliers["blocks"] = 1.0
        server.listings += listOf(
            auction("kelp", Items.DRIED_KELP_BLOCK, 64, 8_000.0, "RivalA"),
            auction("diamond-a", Items.DIAMOND, 1, 400.0, "SellerA"),
            auction("diamond-b", Items.DIAMOND, 1, 410.0, "SellerB"),
            auction("diamond-c", Items.DIAMOND, 1, 395.0, "SellerC"),
        )
        repeat(2) { server.giveItem(Items.DRIED_KELP_BLOCK, 64) }
        return server
    }
}
