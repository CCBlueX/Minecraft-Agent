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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.Items

/**
 * Server messages, player and team chat, the scoreboard and the commands.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpChat(private val server: MockSmpServer) {

    val scoreboardLines = ArrayList<String>()
    val teamChatLog = ArrayList<String>()
    var onTeamChat: ((String) -> Unit)? = null

    private val serverMessages = ArrayDeque<String>()
    private val playerChat = ArrayDeque<Pair<String, String>>()

    fun emitMessage(text: String) {
        serverMessages += text
    }

    fun emitChat(sender: String, text: String) {
        playerChat += sender to text
    }

    fun deliver(smp: Smp) {
        while (serverMessages.isNotEmpty()) smp.onServerMessage(serverMessages.removeFirst())
        while (playerChat.isNotEmpty()) {
            val (sender, text) = playerChat.removeFirst()
            smp.onPlayerChat(sender, text)
        }
        smp.onScoreboard(scoreboardLines)
    }

    fun command(raw: String) {
        val command = raw.trim()
        server.commandLog += command
        if (server.combatTagTicks > 0 && BLOCKED_IN_COMBAT.any(command::startsWith)) {
            server.combatTagViolations++
            return
        }
        when {
            command == "/rtp" -> server.menus.openRtpDimensionMenu()
            command.startsWith("/sethome") -> setHome()
            command.startsWith("/home") -> server.serverHome?.let { server.startWarmup(Vec3.atBottomCenterOf(it)) }
            command == "/sell" -> server.menus.openSellMenu()
            command == "/shop" -> server.menus.openShopMenu()
            command == "/ah manage" -> server.menus.openAuctionManageMenu()
            command.startsWith("/ah sell ") -> server.market.sellHeld(command.substringAfter("sell "))
            command == "/ah" -> server.menus.openAuctionMenu()
            command.startsWith("/order create ") -> server.market.recordPostedOrder(command.substringAfter("create "))
            command == "/orders claim" -> server.menus.openOrdersClaimMenu()
            command == "/orders" -> server.menus.openOrdersMenu()
            command == "/ec" -> server.menus.openEnderChestMenu()
            command == "/graves" -> server.menus.openGravesMenu()
            command.startsWith("/withdraw") -> withdrawHeart()
            command.startsWith("/tc ") -> teamChat(command.substringAfter(' ').trim())
        }
    }

    private fun teamChat(message: String) {
        teamChatLog += message
        onTeamChat?.invoke(message)
    }

    private fun setHome() {
        if (server.serverHome != null && !server.awaitingSetHomeConfirm) {
            server.awaitingSetHomeConfirm = true
            return
        }
        server.awaitingSetHomeConfirm = false
        server.setHomeConfirmCount++
        server.serverHome = server.mcPlayer.blockPosition().toAgent()
    }

    private fun withdrawHeart() {
        val hearts = server.hearts ?: return
        if (hearts <= 1) return
        server.hearts = hearts - 1
        server.giveItem(Items.EMERALD, 1, "§cHeart")
    }

    private companion object {
        private val BLOCKED_IN_COMBAT = listOf(
            "/rtp", "/home", "/sethome", "/sell", "/shop", "/orders", "/ah", "/ec", "/withdraw", "/graves",
        )
    }
}

/**
 * @agent gemini-4-neon
 */
internal val mockCommands: Commands = Commands(
    teleport = TeleportCommands(
        randomTeleport = "/rtp",
        randomTeleportMenu = listOf(MenuButton.ByName("Overworld")),
        home = "/home base",
        setHome = "/sethome base",
        confirmSetHomeTwice = true,
    ),
    market = MarketCommands(
        sell = "/sell",
        shop = "/shop",
        orders = "/orders",
        auction = "/ah",
        auctionSell = "/ah sell {price}",
        auctionManage = "/ah manage",
        postOrder = "/order create {item} {qty} {price}",
        claimOrders = "/orders claim",
    ),
    utility = UtilityCommands(
        enderChest = "/ec",
        graves = "/graves",
        gravesMenu = listOf(MenuButton.ByName("Grave"), MenuButton.ByName("Teleport")),
        withdrawHeart = "/withdraw 1",
        acceptTeleport = "/tpaccept",
        denyTeleport = "/tpdeny",
        teamChat = "/tc {message}",
    ),
)
