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

package net.ccbluex.agent.v26_4_1.paper

import net.ccbluex.agent.bukkit.SmpHost
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.games.smp.Commands
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.RestockOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ServerEvent
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.SmpConfig
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.UtilityCommands
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.OwnAuction
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.function.Consumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A farmer, a trader and a watcher that share a chest on Paper.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpPaperMultiBotTest {
    private val sharedChest = BlockPos(302, 12, 300)
    private val roles = mapOf(
        "PaperFarmer" to Role.FARMER,
        "PaperTrader" to Role.TRADER,
        "PaperWatcher" to Role.WATCHER,
    )
    private val config = SmpConfig(Options(restock = RestockOptions.NONE))
        .withCommands(
            Commands(
                utility = UtilityCommands(
                    enderChest = "/ec",
                    acceptTeleport = "/tpaccept",
                    denyTeleport = "/tpdeny",
                    teamChat = "/tc {message}",
                ),
            ),
        )
        .withStash(StashState(BlockPos(300, 12, 300), sharedChest, isSealed = true))

    @Test
    fun `a team heeds only its own alarms and comes back from its files and backups`(@TempDir dir: File) {
        val host = SmpHost(dir, config)
        val server = StubServer()
        val team = attachTeam(server, host)
        val trader = team.getValue("PaperTrader")

        val raid = "§cRaid alert: RaiderX near 300, 12, 300!"
        for (mate in listOf(team.getValue("PaperFarmer"), trader)) {
            assertIs<ServerEvent.TeamAlert>(mate.onPlayerChat("PaperWatcher", raid).single())
            assertTrue(mate.onPlayerChat("StrangerProbe", raid).isEmpty())
        }

        val auctions = AuctionBook.Snapshot(listOf(OwnAuction(1, Items.DIAMOND, 4, 1_600.0, 100L)))
        for (ticks in listOf(100L, 200L)) {
            trader.restore(assertNotNull(trader.snapshot()).copy(auctions = auctions, ticks = ticks))
            host.saveAll()
            server.flush()
        }
        host.close()
        val file = host.fileFor("PaperTrader")
        assertTrue(File(dir, "${file.name}.bak").isFile, "kept the save before the last")
        file.writeText("{corrupt-on-crash")

        val restarted = attachTeam(StubServer(), SmpHost(dir, config))
        assertEquals(auctions, restarted.getValue("PaperTrader").snapshot()?.auctions)
        for ((name, smp) in restarted) {
            assertEquals(roles[name], smp.config.party.role)
            assertEquals(sharedChest, smp.config.party.sharedChest)
            assertEquals(sharedChest, smp.session?.stash?.chest)
        }
    }

    private fun attachTeam(server: StubServer, host: SmpHost): Map<String, Smp> = roles.mapValues { (name, role) ->
        val bot = server.spawn(name)
        val party = PartyOptions(role, trustedTeammates = roles.keys - name, sharedChest = sharedChest)
        host.attach(bot, config.withParty(party), Consumer {})
        server.begin(bot)
    }
}
