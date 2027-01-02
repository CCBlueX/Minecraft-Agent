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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpTeamTest {

    private class Member(val server: MockSmpServer, val smp: Smp)

    private class Team(val farmer: Member, val trader: Member, val watcher: Member) {
        val all = listOf(farmer, trader, watcher)

        fun runFor(ticks: Int) {
            repeat(ticks) { all.forEach { it.server.runFor(it.smp, 1) } }
        }
    }

    @Test
    fun `a farmer, a trader and a watcher work from one chest and leave it together`() {
        val team = team()
        val farmer = team.farmer.smp
        val trader = team.trader.smp
        val watcher = team.watcher.smp
        team.watcher.server.giveItem(Items.DIAMOND, 4)
        watcher.onServerMessage("§cLavaTrapper has requested that you teleport to them.")
        watcher.onServerMessage("§eRandomStranger has requested to teleport to you.")
        watcher.onServerMessage("§aCoopTrader has requested to teleport to you.")
        team.runFor(360)

        assertTrue(farmer.done("Farming") >= 8, "cut ${farmer.done("Farming")} stalks")
        assertTrue(farmer.done("DepositingSurplus") >= 16, "stored ${farmer.done("DepositingSurplus")}")
        assertTrue(trader.done("PullingSurplus") >= 16, "took ${trader.done("PullingSurplus")}")
        assertTrue(team.trader.server.totalEarned >= 700.0, "earned ${team.trader.server.totalEarned}")
        assertTrue(trader.done("StockingTeam") >= 1)
        assertEquals(0, watcher.count(Stat.TELEPORT_REQUESTS_ACCEPTED))
        assertTrue(watcher.count(Stat.TELEPORT_REQUESTS_DENIED) >= 3)

        team.watcher.server.level.playerNamed("BaseRaider", Vec3(322.5, 10.0, 300.5))
        team.runFor(260)

        assertTrue(watcher.count(Stat.TEAM_ALERTS) >= 1)
        assertTrue(team.watcher.server.chat.teamChatLog.any { "RAID ALERT" in it })
        for (member in team.all) {
            assertTrue(member.smp.done("Evacuating") >= 1, "${member.server.playerName} stayed")
            assertEquals(0, member.server.combatTagViolations)
        }
    }

    private fun team(): Team {
        MinecraftBootstrap.ensureInitialized()
        val world = buildMockSmpTerrain(HOME, LANDINGS.first())
        val level = TestLevel(world)
        val chests = HashMap<BlockPos, Array<McItemStack>>()
        val spawns = listOf(Vec3(303.5, 10.0, 301.0), Vec3(299.5, 10.0, 300.5), Vec3(304.5, 10.0, 296.5))
        val servers = NAMES.mapIndexed { index, name ->
            MockSmpServer(
                mode = Mode.COOP,
                startingBalance = 3500.0,
                warmupDurationTicks = 20,
                evacLanding = LANDINGS[index],
                sharedEnv = SharedWorldEnv(world, level, chests, name),
            ).livingAt(HOME).apply {
                teammates += NAMES
                mcPlayer.snapTo(spawns[index].toMinecraft(), 0f, 0f)
                giveItem(Items.DIAMOND_PICKAXE, 1)
                giveItem(Items.COBBLESTONE, 16)
                giveItem(Items.CHEST, 1)
            }
        }
        for (server in servers) {
            server.chat.onTeamChat = { text ->
                servers.filter { it !== server }.forEach { it.chat.emitChat(server.playerName, text) }
            }
        }
        val (farmer, trader, watcher) = servers
        plant(farmer)
        openMarket(trader)
        return Team(member(farmer, Role.FARMER), member(trader, Role.TRADER), member(watcher, Role.WATCHER))
    }

    private fun plant(server: MockSmpServer) {
        server.placeChest(HOME)
        for (x in 303..312) {
            server.place(McBlocks.DIRT, BlockPos(x, 9, 300))
            server.place(McBlocks.SAND, BlockPos(x, 9, 302))
            server.place(McBlocks.WATER, BlockPos(x, 9, 303))
            for (y in 10..13) server.place(McBlocks.BAMBOO, BlockPos(x, y, 300))
            for (y in 10..12) server.place(McBlocks.SUGAR_CANE, BlockPos(x, y, 302))
        }
    }

    private fun openMarket(server: MockSmpServer) {
        server.sellQuotes += listOf(
            SellQuote(Items.BAMBOO, 20.0, "crops"),
            SellQuote(Items.SUGAR_CANE, 25.0, "crops"),
        )
        server.buyOrders += listOf(
            BuyOrder("order-bamboo", Items.BAMBOO, unitPrice = 45.0, remaining = 128),
            BuyOrder("order-cane", Items.SUGAR_CANE, unitPrice = 55.0, remaining = 128),
        )
        server.listings += listOf(
            shopOffer("totem", Items.TOTEM_OF_UNDYING, 1, 300.0),
            shopOffer("pearls", Items.ENDER_PEARL, 4, 200.0),
            shopOffer("coal", Items.COAL, 16, 100.0),
        )
    }

    private fun member(server: MockSmpServer, role: Role): Member {
        val options = Options(
            mode = Mode.COOP,
            teleport = TeleportOptions(warmupTicks = 20, settleTicks = 2),
            economy = quickEconomy().copy(reserveBalance = 400.0),
            stash = StashOptions(raidDetectRadius = 20.0, packShulkers = false),
            farm = FarmOptions(range = 12.0, replantGaps = false, dryKelp = false, expandReserve = 2),
            restock = RestockOptions.NONE,
        )
        val party = PartyOptions(
            role = role,
            trustedTeammates = NAMES.toSet(),
            sharedChest = HOME,
            patrolRadius = 8.0,
            tpaExpiryTicks = 40L,
            sharedFuel = 8,
        )
        return Member(server, smpOf(server.senses, options, StashState(home = HOME, chest = HOME), party = party))
    }

    @Test
    fun `turns down a stranger's teleport and accepts a teammate's`() {
        val server = MockSmpServer(mode = Mode.COOP, warmupDurationTicks = 40).livingAt(HOME)
        server.teammates += "Ally"
        val options = Options(
            mode = Mode.COOP,
            teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3),
        )
        val smp = smpOf(server.senses, options)
        server.pendingRequest = TeleportRequest(sender = "Trapper", isHere = true, isTeammate = false)
        server.runFor(smp, 5)
        assertEquals(1, server.tpaDenied)
        assertEquals(1, smp.count(Stat.TELEPORT_REQUESTS_DENIED))
        assertTrue("/tpdeny" in server.commandLog)

        server.pendingRequest = TeleportRequest(sender = "Ally", isHere = false, isTeammate = true)
        server.runFor(smp, 5)
        assertEquals(1, server.tpaAccepted)
        assertTrue("/tpaccept" in server.commandLog)
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `lets no teammate the host knows teleport while it carries valuables`() {
        val server = MockSmpServer(mode = Mode.COOP).livingAt(HOME)
        server.giveItem(Items.DIAMOND, 16)
        val smp = smpOf(server.senses, Options(mode = Mode.COOP))
        server.pendingRequest = TeleportRequest(sender = "Ally", isHere = false, isTeammate = true)
        server.runFor(smp, 2)
        assertEquals(1, server.tpaDenied)
        assertEquals(0, server.tpaAccepted)
    }

    @Test
    fun `sets the home where it stands and respects protected blocks`() {
        val server = MockSmpServer(mode = Mode.COOP).livingAt(HOME)
        val session = Session(server.agent, server.senses, SmpConfig())
        val protected = BlockPos(314, 10, 300)
        server.protectedRegion += protected
        assertFalse(session.senses.canModify(protected))

        val moved = BlockPos(305, 10, 305)
        server.mcPlayer.snapTo(305.5, 10.0, 305.5, 0f, 0f)
        session.setServerHome(moved)
        assertEquals(1, server.setHomeConfirmCount)
        assertEquals(moved, server.serverHome)
    }

    private companion object {
        val NAMES = listOf("CoopFarmer", "CoopTrader", "CoopWatcher")
        val LANDINGS = listOf(BlockPos(560, 10, 560), BlockPos(560, 10, 580), BlockPos(580, 10, 560))
    }
}
