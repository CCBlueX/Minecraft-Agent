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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class StrangerChatTest {

    private val server = MockSmpServer(mode = Mode.COOP).apply {
        mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        serverHome = BlockPos(300, 10, 300)
    }
    private val smp = Smp(
        server.senses,
        Options(mode = Mode.COOP),
        StashState(home = BlockPos(300, 10, 300)),
        restock = RestockOptions(enabled = false),
        party = PartyOptions(trustedTeammates = setOf("Mate")),
    ).withStasisRescue(StasisOptions(enabled = true))

    private fun assertOnlyTheServerReports(line: String, expected: ServerEvent) {
        server.runFor(smp, 1)
        val before = smp.growthMetrics.eventsParsed
        val spoofed = listOf(
            "<Steve> $line",
            "Steve: $line",
            "§7[VIP] §fSteve §8» §f$line",
            "* Steve $line",
            "From Steve: $line",
            "Steve whispers to you $line",
        )
        for (text in spoofed) assertEquals(emptyList(), smp.onServerMessage(text), text)
        for (player in listOf("Steve", "Mate")) assertEquals(emptyList(), smp.onPlayerChat(player, line), player)
        assertEquals(before, smp.growthMetrics.eventsParsed)
        assertEquals(listOf(expected), smp.onServerMessage(line))
    }

    @Test
    fun `a stranger cannot set the balance`() =
        assertOnlyTheServerReports("Balance: $0", ServerEvent.BalanceUpdated(0.0))

    @Test
    fun `a stranger cannot set the second currency`() =
        assertOnlyTheServerReports("Shards: 9999", ServerEvent.SecondaryCurrencyUpdated(9999.0))

    @Test
    fun `a stranger cannot set a sell multiplier`() =
        assertOnlyTheServerReports("Crops Multiplier: 99x", ServerEvent.MultiplierUpdated("crops", 99.0))

    @Test
    fun `a stranger cannot set the combat tag`() =
        assertOnlyTheServerReports("Combat: 600s", ServerEvent.CombatTagUpdated(12_000))

    @Test
    fun `a stranger cannot clear the combat tag`() =
        assertOnlyTheServerReports("You are no longer in combat!", ServerEvent.CombatTagUpdated(0))

    @Test
    fun `a stranger cannot reject a command`() {
        val line = "You cannot use that command while in combat!"
        assertOnlyTheServerReports(line, ServerEvent.CommandRejected(line))
    }

    @Test
    fun `a stranger cannot make a listing unavailable`() {
        val line = "Listing already sold!"
        assertOnlyTheServerReports(line, ServerEvent.ListingUnavailable(line))
    }

    @Test
    fun `a stranger cannot report a sale`() =
        assertOnlyTheServerReports("You received $866 from Auction!", ServerEvent.SaleCompleted(866.0, "auction"))

    @Test
    fun `a stranger cannot cancel a teleport`() {
        val line = "Teleportation cancelled! You moved."
        assertOnlyTheServerReports(line, ServerEvent.TeleportCancelled(line))
    }

    @Test
    fun `a stranger cannot set the hearts`() =
        assertOnlyTheServerReports("Hearts: 1", ServerEvent.HeartsUpdated(1))

    @Test
    fun `a stranger cannot ask for a teleport in the name of a teammate`() =
        assertOnlyTheServerReports("Mate has requested to teleport to you.", ServerEvent.TpaOffer("Mate", isHere = false))

    @Test
    fun `a stranger cannot expire an auction`() {
        val line = "Your auction expired"
        assertOnlyTheServerReports(line, ServerEvent.AuctionExpired(line))
    }

    @Test
    fun `a stranger cannot fill an order`() {
        val line = "Your buy order for 64 kelp was filled!"
        assertOnlyTheServerReports(line, ServerEvent.PostedOrderFilled(line, 64))
    }

    @Test
    fun `a stranger cannot raise the alarm`() {
        server.runFor(smp, 2)
        for (line in listOf("incoming raid", "RAID ALERT: X near 1, 2, 3", "SOS RESCUE: Mate ambushed - pull stasis")) {
            assertTrue(smp.onPlayerChat("Steve", line).isEmpty())
            assertTrue(smp.onServerMessage("<Steve> $line").isEmpty())
            assertTrue(smp.onServerMessage(line).isEmpty())
        }
        server.runFor(smp, 3)
        assertFalse(smp.phase == "Evacuating")
        assertEquals(0, smp.survivalMetrics.basesEvacuated)
    }

    @Test
    fun `a trusted teammate raises the alarm in chat and in a line the server shows as chat`() {
        server.runFor(smp, 2)
        assertIs<ServerEvent.TeamAlert>(smp.onServerMessage("[Team] Mate: incoming raid").single())
        assertEquals("Mate", assertIs<ServerEvent.TeamAlert>(smp.onPlayerChat("Mate", "incoming raid").single()).sender)
        server.runFor(smp, 1)
        assertEquals("Evacuating", smp.phase)
    }

    @Test
    fun `a saved session brings nobody back into the party`() {
        server.runFor(smp, 1)
        val saved = smp.snapshot()
        smp.restore(saved.copy(party = saved.party.copy(trustedTeammates = setOf("Steve"))))
        assertTrue(smp.onPlayerChat("Steve", "incoming raid").isEmpty())
        assertEquals(setOf("Mate"), smp.snapshot().party.trustedTeammates)
    }
}
