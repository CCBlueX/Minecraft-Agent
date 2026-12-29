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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.RoundSenses
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.world.item.Item
import kotlin.math.roundToLong

/**
 * Facts and command hooks an SMP game mode needs from its host, independent of any specific server: command dispatch,
 * spawn and home state, combat-tag and teleport timers, optional virtual economy, heart-based survival state, graves,
 * incoming teleport requests and land-claim edit checks.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public interface Senses : RoundSenses {

    /**
     * Dispatches a server command such as `/home base` or `/sell`.
     */
    public fun sendCommand(command: String)

    /**
     * Server command templates for teleports, trading and utilities.
     */
    public val commands: Commands get() = Commands.NONE

    /**
     * Whether the agent currently stands inside a protected spawn region.
     */
    public val isInSpawn: Boolean get() = false

    /**
     * Radius in blocks of the protected spawn region around [ownSpawn].
     */
    public val spawnRadius: Double get() = 128.0

    /**
     * Saved home position the server keeps for the agent; null when none is saved yet.
     */
    public val serverHome: BlockPos? get() = null

    /**
     * Notifies the host that the agent saved its server home at [pos].
     */
    public fun onHomeSet(pos: BlockPos) {}

    /**
     * Ticks remaining on the server's PvP combat tag; commands and logout are unsafe while above 0.
     */
    public val combatTagTicks: Int get() = 0

    /**
     * Whether the agent is currently combat-tagged.
     */
    public val isCombatTagged: Boolean get() = combatTagTicks > 0

    /**
     * Ticks remaining before teleport commands may be used again.
     */
    public val teleportCooldownTicks: Int get() = 0

    /**
     * Virtual economy readings and market quotes; null on non-economy servers.
     */
    public val economy: Economy? get() = null

    /**
     * Current heart count on a heart-stealing server; null when the server does not track hearts separately.
     */
    public val hearts: Int? get() = null

    /**
     * Maximum natural hearts allowed on a heart-stealing server.
     */
    public val maxHearts: Int get() = 20

    /**
     * Matches withdrawn heart items carried in inventory; null when none exist on the server.
     */
    public val heartItem: ItemMatch? get() = null

    /**
     * Active death grave awaiting item recovery; null when none exists.
     */
    public val activeGrave: Grave? get() = null

    /**
     * Notifies the host that [grave] was recovered or abandoned.
     */
    public fun onGraveCleared(grave: Grave) {}

    /**
     * Latest incoming player teleport request awaiting acceptance or denial; null when none is pending.
     */
    public val pendingTeleportRequest: TeleportRequest? get() = null

    /**
     * Notifies the host after accepting or denying [request].
     */
    public fun onTeleportRequestHandled(request: TeleportRequest, accepted: Boolean) {}

    /**
     * Whether the agent is allowed to break or place blocks at [pos] (outside spawn, claims and teammate builds).
     */
    public fun canModify(pos: BlockPos): Boolean = true

    /**
     * Wall-clock timestamp in milliseconds used for grave expiration checks.
     */
    public val clockMillis: Long get() = System.currentTimeMillis()

    /**
     * Drains newly received raw server chat, actionbar or status lines since the last tick for [StatusParser].
     *
     * @agent gemini-4-neon
     */
    public fun drainServerLines(): List<String> = emptyList()

    /**
     * Latest scoreboard sidebar lines exposed by the host; empty when unavailable.
     *
     * @agent gemini-4-neon
     */
    public val scoreboardLines: List<String> get() = emptyList()
}

/**
 * Server command templates grouped by role.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Commands @JvmOverloads constructor(
    public val teleport: TeleportCommands = TeleportCommands(),
    public val market: MarketCommands = MarketCommands(),
    public val utility: UtilityCommands = UtilityCommands(),
) {
    /**
     * Builds the command string to list the held item on the auction house at [price]; null when no
     * [MarketCommands.auctionSell] template is configured.
     *
     * @agent gemini-4-neon
     */
    public fun sellAuction(price: Long): String? {
        val template = market.auctionSell?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        val safePrice = price.coerceAtLeast(1L).toString()
        return if ("{price}" in template) {
            template.replace("{price}", safePrice)
        } else {
            "$template $safePrice"
        }
    }

    /**
     * Builds the command string to list the held item on the auction house at [price], rounded to the nearest whole
     * currency unit.
     *
     * @agent gemini-4-neon
     */
    public fun sellAuction(price: Double): String? = sellAuction(price.roundToLong().coerceAtLeast(1L))

    /**
     * Builds the command string to post a player buy order for [quantity] of [item] at [unitPrice] each; null when
     * [MarketCommands.postOrder] is not configured.
     *
     * @agent gemini-4-neon
     */
    public fun postOrder(item: Item, quantity: Int, unitPrice: Long): String? {
        val template = market.postOrder?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        if (quantity <= 0) return null
        val itemName = item.id.substringAfter(':')
        val safePrice = unitPrice.coerceAtLeast(1L).toString()
        val qtyText = quantity.toString()
        return if ("{item}" in template || "{qty}" in template || "{quantity}" in template || "{price}" in template) {
            template
                .replace("{item}", itemName)
                .replace("{qty}", qtyText)
                .replace("{quantity}", qtyText)
                .replace("{price}", safePrice)
        } else {
            "$template $itemName $qtyText $safePrice"
        }
    }

    /**
     * Builds the command string to post a player buy order for [quantity] of [item] at [unitPrice] each, rounded to
     * the nearest whole currency unit.
     *
     * @agent gemini-4-neon
     */
    public fun postOrder(item: Item, quantity: Int, unitPrice: Double): String? =
        postOrder(item, quantity, unitPrice.roundToLong().coerceAtLeast(1L))

    /**
     * Builds the command string to broadcast [message] in team or party chat; null when [UtilityCommands.teamChat] is
     * not configured or [message] is blank.
     *
     * @agent gemini-4-neon
     */
    public fun teamChat(message: String): String? {
        val template = utility.teamChat?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        val clean = message.trim()
        if (clean.isEmpty()) return null
        return if ("{message}" in template) template.replace("{message}", clean) else "$template $clean"
    }

    public companion object {
        @JvmField
        public val NONE: Commands = Commands()
    }
}

/**
 * Teleport and home command templates.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class TeleportCommands @JvmOverloads constructor(
    public val randomTeleport: String? = null,
    public val randomTeleportMenu: List<MenuButton> = emptyList(),
    public val home: String? = null,
    public val setHome: String? = null,
    public val confirmSetHomeTwice: Boolean = false,
    public val dimensionRandomTeleport: Map<String, List<MenuButton>> = emptyMap(),
)

/**
 * Economy, shop, order-book and auction command templates.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MarketCommands @JvmOverloads constructor(
    public val sell: String? = null,
    public val shop: String? = null,
    public val orders: String? = null,
    public val auction: String? = null,
    public val auctionSell: String? = null,
    public val auctionManage: String? = null,
    public val postOrder: String? = null,
    public val claimOrders: String? = null,
)

/**
 * Storage, grave recovery, heart withdrawal, team-chat and teleport-request command templates.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class UtilityCommands @JvmOverloads constructor(
    public val enderChest: String? = null,
    public val graves: String? = null,
    public val gravesMenu: List<MenuButton> = emptyList(),
    public val withdrawHeart: String? = null,
    public val acceptTeleport: String? = null,
    public val denyTeleport: String? = null,
    public val teamChat: String? = null,
)

/**
 * A recorded death grave at [pos], created at [createdAtMillis].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Grave @JvmOverloads constructor(
    public val pos: BlockPos,
    public val createdAtMillis: Long,
    public val causedByLava: Boolean = false,
)

/**
 * An incoming teleport request from [sender]; [isHere] is true when the sender asks to pull the agent to them.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class TeleportRequest(
    public val sender: String,
    public val isHere: Boolean,
    public val isTeammate: Boolean,
)
