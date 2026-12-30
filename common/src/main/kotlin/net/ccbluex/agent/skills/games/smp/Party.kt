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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import kotlin.math.roundToInt

/**
 * Co-op SMP party coordination: anti-trap TPA verification and expiry on [ServerEvent.TpaOffer], shared-chest crop
 * handoffs between [Role.FARMER] and [Role.TRADER], shared consumable restocking, and [Role.WATCHER] perimeter patrol
 * with early raider detection and team-chat evacuation callouts.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object Party {

    private val SHARED_FUELS: Set<Item> = setOf(Items.COAL, Items.CHARCOAL, Items.COAL_BLOCK)
    internal val SHARED_TRADE_GOODS: Set<Item> = COMMODITIES - Items.COBBLESTONE
    private const val WATCHER_EXTRA_RANGE = 16.0
    private const val SELF_KEEP_TOTEMS = 1
    private const val SELF_KEEP_PEARLS = 2
    private const val SELF_KEEP_FUEL = 4

    /**
     * Whether [sender] belongs to [options.trustedTeammates] or is recognized as a teammate by [senses].
     */
    @JvmStatic
    public fun isTrustedTeammate(
        sender: String,
        agent: Agent,
        senses: Senses,
        options: PartyOptions,
    ): Boolean {
        if (options.trustedTeammates.any { it.equals(sender, ignoreCase = true) }) return true
        return agent.body.players().any {
            it.scoreboardName.equals(sender, ignoreCase = true) && senses.isTeammate(it)
        }
    }

    /**
     * Whether the agent currently carries unbanked high-value loot that makes accepting a teleport unsafe.
     */
    @JvmStatic
    public fun hasHighValueUnbankedLoot(agent: Agent, senses: Senses): Boolean =
        Stash.countStashable(agent, senses) > 0

    /**
     * Evaluates an incoming [ServerEvent.TpaOffer] against trusted teammates, expiry, combat tag, unbanked loot and
     * mode rules without sending commands. When [allowRescue] is true (after a verified teammate SOS alert), inbound
     * non-`isHere` `/tpa` rescue offers from trusted teammates are permitted even while carrying unbanked loot.
     */
    @JvmStatic
    @JvmOverloads
    public fun evaluateTpaOffer(
        offer: ServerEvent.TpaOffer,
        receivedAtTick: Long,
        nowTicks: Long,
        agent: Agent,
        senses: Senses,
        mode: Mode = Mode.COOP,
        options: PartyOptions = PartyOptions(),
        allowRescue: Boolean = false,
    ): TpaVerdict = when {
        nowTicks - receivedAtTick >= options.tpaExpiryTicks.coerceAtLeast(1L) -> TpaVerdict.EXPIRED
        !isTrustedTeammate(offer.sender, agent, senses, options) -> TpaVerdict.DENY_UNTRUSTED
        senses.isCombatTagged -> TpaVerdict.DENY_COMBAT_TAGGED
        hasHighValueUnbankedLoot(agent, senses) && (offer.isHere || !allowRescue) -> TpaVerdict.DENY_UNBANKED_LOOT
        offer.isHere && mode != Mode.COOP && options.role == Role.GENERAL -> TpaVerdict.DENY_MODE_DISALLOWS_HERE
        else -> TpaVerdict.ACCEPT
    }

    /**
     * Evaluates [pending] and dispatches `/tpaccept` or `/tpdeny` when configured; returns the resulting [TpaVerdict].
     */
    @JvmStatic
    @JvmOverloads
    public fun handleTpaOffer(
        pending: PendingTpa,
        nowTicks: Long,
        agent: Agent,
        senses: Senses,
        mode: Mode = Mode.COOP,
        options: PartyOptions = PartyOptions(),
        allowRescue: Boolean = false,
    ): TpaVerdict {
        val verdict = evaluateTpaOffer(
            offer = pending.offer,
            receivedAtTick = pending.receivedAtTick,
            nowTicks = nowTicks,
            agent = agent,
            senses = senses,
            mode = mode,
            options = options,
            allowRescue = allowRescue,
        )
        if (verdict == TpaVerdict.EXPIRED) return verdict
        val utility = senses.commands.utility
        if (verdict == TpaVerdict.ACCEPT && utility.acceptTeleport != null) {
            senses.sendCommand(utility.acceptTeleport)
            return TpaVerdict.ACCEPT
        }
        utility.denyTeleport?.let(senses::sendCommand)
        return if (verdict == TpaVerdict.ACCEPT) TpaVerdict.DENY_UNTRUSTED else verdict
    }

    /**
     * Cardinal perimeter patrol points around [home] at [radius] blocks for [Role.WATCHER].
     */
    @JvmStatic
    public fun patrolWaypoints(home: BlockPos, radius: Double): List<BlockPos> {
        val r = radius.roundToInt().coerceAtLeast(3)
        return listOf(home.offset(r, 0, 0), home.offset(0, 0, r), home.offset(-r, 0, 0), home.offset(0, 0, -r))
    }

    /**
     * Scans for an untrusted player approaching [home] or the watcher's perimeter; returns the nearest intruder or
     * null when clear.
     */
    @JvmStatic
    public fun detectEarlyRaider(
        agent: Agent,
        senses: Senses,
        home: BlockPos,
        options: Options,
        party: PartyOptions,
    ): Player? {
        val self = agent.body.player
        val radius = maxOf(options.stash.raidDetectRadius, party.patrolRadius + WATCHER_EXTRA_RANGE)
        return agent.body.players()
            .asSequence()
            .filter { other ->
                other !== self && other.isAlive && !other.isSpectator &&
                    !isTrustedTeammate(other.scoreboardName, agent, senses, party) &&
                    (home.closerToCenterThan(other.position(), radius) || self.distanceTo(other) <= radius)
            }
            .minByOrNull { it.distanceTo(self) }
    }

    /**
     * Formats and dispatches a team-chat raid warning via [Commands.teamChat]; returns true when sent.
     */
    @JvmStatic
    public fun emitRaidWarning(senses: Senses, raider: Player, home: BlockPos): Boolean {
        val text = "RAID ALERT: ${raider.scoreboardName} near ${home.toShortString()} - evacuate base"
        val cmd = senses.commands.teamChat(text) ?: return false
        senses.sendCommand(cmd)
        return true
    }

    /**
     * Deposits surplus harvested commodities from a [Role.FARMER]'s inventory into the shared team [chest], keeping up
     * to [keepReserve] items per crop for plot expansion; returns how many items were deposited.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun depositFarmSurplus(
        agent: Agent,
        chest: BlockPos,
        keepReserve: Int = 8,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (abort.asBoolean || !agent.body.player.isAlive) return 0
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        val inventory = agent.body.player.inventory
        var moved = 0
        try {
            val remainingByItem = HashMap<Item, Int>()
            for (slot in 0 until Inventory.INVENTORY_SIZE) {
                val s = inventory.getItem(slot)
                if (!s.isEmpty && s.item in SHARED_TRADE_GOODS) remainingByItem.merge(s.item, s.count, Int::plus)
            }
            val eligible = menu.slots.filter {
                it.isPlayerInventory && it.containerSlot < Inventory.INVENTORY_SIZE &&
                    !it.item.isEmpty && it.item.item in SHARED_TRADE_GOODS
            }
            for (slot in eligible) {
                if (abort.asBoolean || agent.body.containerMenu !== menu || !hasFreeContainerSlot(menu)) break
                val item = slot.item.item
                val total = remainingByItem[item] ?: 0
                if (total - slot.item.count < keepReserve) continue
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val delta = (before - inventory.getItem(slot.containerSlot).count).coerceAtLeast(0)
                moved += delta
                remainingByItem[item] = (total - delta).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return moved
    }

    /**
     * Pulls tradeable commodities from the shared team [chest] into a [Role.TRADER]'s inventory while keeping at least
     * one free slot and leaving team consumables untouched; returns how many items were pulled.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun pullSharedSurplus(
        agent: Agent,
        chest: BlockPos,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (abort.asBoolean || !agent.body.player.isAlive) return 0
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var pulled = 0
        try {
            val targets = menu.slots.filter {
                !it.isPlayerInventory && !it.item.isEmpty && it.item.item in SHARED_TRADE_GOODS
            }
            for (slot in targets) {
                if (abort.asBoolean || agent.body.containerMenu !== menu) break
                if (freePlayerSlots(agent) <= 1) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = menu.slots.firstOrNull { it.index == slot.index }?.item?.count ?: 0
                pulled += (before - after).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return pulled
    }

    /**
     * Stocks team consumables (totems, ender pearls and fuel) from a [Role.TRADER]'s surplus into the shared [chest]
     * whenever the chest is below [targets]; returns how many consumable items were stocked.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun stockSharedConsumables(
        agent: Agent,
        chest: BlockPos,
        targets: SharedConsumableTargets = SharedConsumableTargets(),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (abort.asBoolean || !agent.body.player.isAlive) return 0
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var stocked = 0
        try {
            stocked += depositNeededConsumable(agent, menu, targets.minTotems, SELF_KEEP_TOTEMS, abort) {
                it.`is`(Items.TOTEM_OF_UNDYING)
            }
            stocked += depositNeededConsumable(agent, menu, targets.minEnderPearls, SELF_KEEP_PEARLS, abort) {
                it.`is`(Items.ENDER_PEARL)
            }
            stocked += depositNeededConsumable(agent, menu, targets.minFuel, SELF_KEEP_FUEL, abort) {
                !it.isEmpty && it.item in SHARED_FUELS
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return stocked
    }

    private suspend fun depositNeededConsumable(
        agent: Agent,
        menu: ContainerMenu,
        chestTarget: Int,
        selfKeep: Int,
        abort: BooleanSupplier,
        match: (ItemStack) -> Boolean,
    ): Int {
        if (chestTarget <= 0) return 0
        val inventory = agent.body.player.inventory
        var inChest = menu.slots.filter { !it.isPlayerInventory && match(it.item) }.sumOf { it.item.count }
        if (inChest >= chestTarget) return 0
        var carried = countCarriedMatching(inventory, match)
        var moved = 0
        val playerSlots = menu.slots.filter {
            it.isPlayerInventory && it.containerSlot < Inventory.INVENTORY_SIZE && match(it.item)
        }
        for (slot in playerSlots) {
            if (abort.asBoolean || agent.body.containerMenu !== menu || inChest >= chestTarget) break
            val needed = chestTarget - inChest
            val canDepositStack = carried - slot.item.count >= selfKeep || carried >= selfKeep + needed
            if (!canDepositStack || !hasFreeContainerSlot(menu)) continue
            val before = slot.item.count
            agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
            waitTicks(1)
            val delta = (before - inventory.getItem(slot.containerSlot).count).coerceAtLeast(0)
            moved += delta
            inChest += delta
            carried = (carried - delta).coerceAtLeast(0)
        }
        return moved
    }

    private fun countCarriedMatching(inventory: Inventory, match: (ItemStack) -> Boolean): Int {
        var total = (0 until Inventory.INVENTORY_SIZE)
            .filter { match(inventory.getItem(it)) }
            .sumOf { inventory.getItem(it).count }
        val offhand = inventory.getItem(Inventory.SLOT_OFFHAND)
        if (match(offhand)) total += offhand.count
        return total
    }

    private fun hasFreeContainerSlot(menu: ContainerMenu): Boolean =
        menu.slots.any { !it.isPlayerInventory && it.item.isEmpty }

    private fun freePlayerSlots(agent: Agent): Int =
        (0 until Inventory.INVENTORY_SIZE).count { agent.body.player.inventory.getItem(it).isEmpty }
}
