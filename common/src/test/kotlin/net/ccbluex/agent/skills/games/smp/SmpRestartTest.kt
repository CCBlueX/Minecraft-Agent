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

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpRestartTest {

    @Test
    fun `knows its auctions, base and prices after a restart`() {
        val (forgetfulServer, _) = reconnect(isRestored = false)
        assertTrue(forgetfulServer.market.ownAuctions.size >= 2, "without a memory it has to list twice")

        val (server, smp) = reconnect(isRestored = true)
        assertEquals(1, server.market.ownAuctions.size, "listed again")
        assertEquals(1, smp.auctions.auctions.size)
        val session = assertNotNull(smp.session)
        assertEquals(HOME, session.stash.home)
        assertTrue(session.trader.fairValue.trackedItems >= 1)
    }

    private fun reconnect(isRestored: Boolean): Pair<MockSmpServer, Smp> {
        val server = MockSmpServer(startingBalance = 3_000.0).livingAt(HOME)
        server.market.instantAuctionSell = false
        server.market.ownAuctionBuyDelayTicks = 200
        server.sellQuotes += SellQuote(Items.DRIED_KELP_BLOCK, 60.0, "blocks")
        server.multipliers["blocks"] = 1.0
        server.listings += listOf(
            auction("kelp", Items.DRIED_KELP_BLOCK, 64, 8_000.0, "RivalA"),
            auction("diamond-1", Items.DIAMOND, 1, 400.0, "A"),
            auction("diamond-2", Items.DIAMOND, 1, 410.0, "B"),
            auction("diamond-3", Items.DIAMOND, 1, 395.0, "C"),
        )
        for (slot in 0..1) server.mcPlayer.inventory.setItem(slot, mcStack(Items.DRIED_KELP_BLOCK, 64))
        val options = Options(
            economy = quickEconomy().copy(auctionCooldownTicks = 4, auctionSlots = 1),
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        )
        val first = smpOf(server.senses, options, StashState(home = HOME))
        server.runFor(first, 10)
        val known = assertNotNull(first.snapshot())
        first.stop(server.agent)
        server.agent.game = null

        val second = smpOf(server.senses, options)
        if (isRestored) second.restore(known)
        server.runFor(second, 12)
        return server to second
    }

    @Test
    fun `finishes an order after a restart from the disk`(@TempDir folder: File) {
        val (server, first, chest) = largeOrderScene()
        for (tick in 0 until 120) {
            if (server.buyOrders.single().remaining <= 128) break
            server.runFor(first, 1)
        }
        server.runFor(first, 4)
        val inNether = StashState(
            home = BlockPos(40, 64, 40),
            chest = BlockPos(41, 64, 40),
            isSealed = true,
            stashedItems = 12,
            sealPos = BlockPos(40, 66, 40),
            dimensionId = Level.NETHER,
        )
        val played = assertNotNull(first.snapshot())
        val bases = played.bases
        val known = played.copy(bases = bases.copy(stashes = bases.stashes + (Level.NETHER to inNether)))
        first.stop(server.agent)
        server.agent.game = null

        val file = snapshotFile(File(folder, "bot.json"))
        file.save(known)
        file.flush()
        assertEquals(listOf("bot.json"), folder.list().orEmpty().toList())
        assertEquals(known, file.load().join())

        val session = Session(server.agent, server.senses, SmpConfig())
        session.restore(known)
        server.dimensionId = Level.NETHER
        assertEquals(inNether, session.stash)
        assertNull(session.raidOn(known.bases.stashes.getValue(Level.OVERWORLD)), "feared a raid in another world")
        server.dimensionId = Level.OVERWORLD
        assertEquals(HOME, session.stash.home)

        val options = Options(
            economy = quickEconomy(),
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        )
        val second = smpOf(server.senses, options, file = file)
        server.runFor(second, 200)
        assertEquals(0, server.buyOrders.single().remaining)
        assertEquals(0, server.storedIn(chest))
    }

    @Test
    fun `reads a file with unknown entries but not a broken one`(@TempDir folder: File) {
        val file = snapshotFile(File(folder, "bot.json"))
        file.file.writeText("""{"somethingNew": 1, "ticks": 42}""")
        assertEquals(42L, file.load().join()?.ticks)
        file.file.writeText("{broken")
        assertNull(file.load().join())
    }

    @Test
    fun `saves what it was given even when it never played`(@TempDir folder: File) {
        val file = snapshotFile(File(folder, "bot.json"))
        val smp = smpOf(MockSmpServer().senses, file = file)
        smp.restore(SmpSnapshot(ticks = 42L))
        smp.save()
        assertEquals(42L, file.load().join()?.ticks)
    }
}
