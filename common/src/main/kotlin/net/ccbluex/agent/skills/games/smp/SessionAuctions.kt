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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.market.AuctionAction
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.RepriceReason
import net.ccbluex.agent.skills.market.TrackedAuction
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.market.clickMenuSteps
import net.ccbluex.agent.skills.market.withdrawFromMenu
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.math.floor

private const val AUCTION_RETRY_TICKS = 20L
private const val ORDER_RESTOCK_RETRY_TICKS = 40L

private val ORDER_INPUT_CANDIDATES: List<Item> = listOf(
    Items.KELP,
    Items.SUGAR_CANE,
    Items.BAMBOO,
    Items.RAW_IRON,
    Items.WHEAT,
)

/**
 * Active auction-slot repricing, floor reclamation, multi-trip partial buy-order restocking and processing-arbitrage
 * buy-order posting routines for [Session].
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsAuctionMaintenance(): Boolean {
    if (ticks < auctionRetryAt || ticks < tradeRetryAt) return false
    val economy = effectiveEconomy() ?: return false
    val market = senses.commands.market
    if (market.auctionManage == null && market.auction == null) return false
    val live = options.economy.live
    return auctionBook.evaluateRepricing(
        economy = economy,
        nowTicks = ticks,
        taxRate = live.auctionTaxRate,
        undercutRatio = live.auctionUndercutRatio,
        minListPrice = live.minAuctionPrice,
    ).isNotEmpty()
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.maintainAuctionBook() {
    val economy = effectiveEconomy() ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    val live = options.economy.live
    val action = auctionBook.evaluateRepricing(
        economy = economy,
        nowTicks = ticks,
        taxRate = live.auctionTaxRate,
        undercutRatio = live.auctionUndercutRatio,
        minListPrice = live.minAuctionPrice,
    ).firstOrNull() ?: return
    val reclaimed = reclaimTrackedAuction(action.auction, action.reason)
    if (reclaimed <= 0) {
        auctionRetryAt = ticks + AUCTION_RETRY_TICKS
        return
    }
    when (action) {
        is AuctionAction.Reprice -> relistReclaimed(action)
        is AuctionAction.ReclaimToFloor -> liquidateFloorReclaim(action, economy, reclaimed)
    }
}

private suspend fun Session.relistReclaimed(action: AuctionAction.Reprice) {
    val inv = agent.body.player.inventory
    val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
        val s = inv.getItem(it)
        s.`is`(action.auction.item) && s.count == action.auction.quantity
    } ?: inv.slotOf(ItemMatch.of(action.auction.item))
    if (slot < 0) {
        auctionBook.markReclaimed(action.auction.listingId)
        auctionRetryAt = ticks + AUCTION_RETRY_TICKS
        return
    }
    val before = inv.getItem(slot).count
    val scaledPrice = if (action.auction.quantity > 0 && before != action.auction.quantity) {
        floor(action.newPrice * before / action.auction.quantity).coerceAtLeast(1.0)
    } else {
        action.newPrice
    }
    val command = senses.commands.sellAuction(scaledPrice)
    if (command == null) {
        auctionBook.markReclaimed(action.auction.listingId)
        auctionRetryAt = ticks + AUCTION_RETRY_TICKS
        return
    }
    agent.body.hold(slot)
    senses.sendCommand(command)
    waitTicks(2)
    agent.body.releaseHotbarSlot()
    val after = inv.getItem(slot).count
    if (before > after) {
        auctionBook.markRepriced(action.auction.listingId, scaledPrice, ticks, newQuantity = before - after)
        auctionsRepriced++
        auctionRetryAt = ticks + options.economy.live.auction.repriceCooldownTicks
    } else {
        auctionBook.markReclaimed(action.auction.listingId)
        auctionRetryAt = ticks + AUCTION_RETRY_TICKS
    }
}

private suspend fun Session.liquidateFloorReclaim(
    action: AuctionAction.ReclaimToFloor,
    economy: Economy,
    reclaimed: Int,
) {
    auctionBook.markFloorReclaimed(action.auction.listingId)
    auctionsReclaimed++
    val order = Trading.bestOrderFor(economy, action.auction.item, reclaimed)
    val directUnit = Trading.directUnitPrice(economy, action.auction.item)
    val sold = if (order != null && order.unitPrice > directUnit) {
        deliverOrder(order, minOf(reclaimed, auctionBook.remainingFor(order))).also {
            marketCache.markOrderDelivered(order, it)
        }
    } else {
        directSell(action.auction.item, reclaimed)
    }
    if (sold > 0) itemsSold += sold
    auctionRetryAt = ticks + options.economy.live.auction.repriceCooldownTicks
}

private suspend fun Session.reclaimTrackedAuction(auction: TrackedAuction, reason: RepriceReason): Int {
    val market = senses.commands.market
    val manageCmd = market.auctionManage
    val openCmd = manageCmd ?: market.auction ?: return 0
    val navStep = if (manageCmd == null) {
        val cfg = options.economy.live.auction
        if (reason == RepriceReason.EXPIRED) cfg.expiredButton else cfg.manageButton
    } else {
        null
    }
    val before = agent.body.player.inventory.countItem(auction.item)
    val spec = options.economy.shopMenu.copy(confirm = null)
    val steps = listOfNotNull(navStep, MenuButton.ByItem(ItemMatch.of(auction.item)))
    val clickOutcome = agent.clickMenuSteps(
        openCommand = { senses.sendCommand(openCmd) },
        steps = steps,
        spec = spec,
        abort = abortCheck(),
    )
    if (clickOutcome is MenuOutcome.Succeeded) waitTicks(1)
    var reclaimed = (agent.body.player.inventory.countItem(auction.item) - before).coerceAtLeast(0)
    if (reclaimed == 0 && navStep == null && !abortCheck().asBoolean) {
        val withdrawOutcome = agent.withdrawFromMenu(
            openCommand = { senses.sendCommand(openCmd) },
            items = ItemMatch.of(auction.item),
            maxCount = auction.quantity,
            spec = spec,
            abort = abortCheck(),
        )
        if (withdrawOutcome is MenuOutcome.Succeeded) waitTicks(1)
        reclaimed = (agent.body.player.inventory.countItem(auction.item) - before).coerceAtLeast(0)
    }
    return reclaimed
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.needsOrderTripRestock(): Boolean {
    if (ticks < orderRestockRetryAt || ticks < tradeRetryAt || senses.commands.market.orders == null) return false
    val chest = orderSourceChest()?.takeIf { agent.body.level.getBlockState(it).`is`(Blocks.CHEST) }
    val economy = if (chest != null && freeInventorySlots() > 0) effectiveEconomy() else null
    val order = economy?.let(::bestRestockableOrder) ?: return false
    return agent.body.player.inventory.countItem(order.item) < auctionBook.remainingFor(order)
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.pullForPartialOrder() {
    val economy = effectiveEconomy() ?: return
    val chest = orderSourceChest() ?: return
    val order = bestRestockableOrder(economy) ?: return
    val carried = agent.body.player.inventory.countItem(order.item)
    val remaining = (auctionBook.remainingFor(order) - carried).coerceAtLeast(0)
    val capacity = freeInventorySlots() * 64
    val needed = auctionBook.nextTripQuantity(order.copy(remaining = remaining), capacity)
    if (needed <= 0) {
        orderRestockRetryAt = ticks + ORDER_RESTOCK_RETRY_TICKS
        return
    }
    val pulled = pullExactFromChest(chest, order.item, needed)
    if (pulled > 0) {
        if (chest == partyOptions.sharedChest) sharedPulled += pulled
        auctionBook.trackOrder(order)
    } else {
        orderRestockRetryAt = ticks + ORDER_RESTOCK_RETRY_TICKS
    }
}

private fun Session.orderSourceChest(): BlockPos? = partyOptions.sharedChest ?: activeStash().chest

private fun Session.bestRestockableOrder(economy: Economy): BuyOrder? = economy.buyOrders
    .asSequence()
    .filter { order ->
        val left = auctionBook.remainingFor(order)
        left > 0 && order.unitPrice > Trading.directUnitPrice(economy, order.item)
    }
    .maxWithOrNull(compareBy<BuyOrder> { it.unitPrice }.thenBy { auctionBook.remainingFor(it) })

internal fun Session.freeInventorySlots(): Int {
    val inv = agent.body.player.inventory
    return (0 until Inventory.INVENTORY_SIZE).count { inv.getItem(it).isEmpty }
}

private suspend fun Session.pullExactFromChest(chest: BlockPos, item: Item, maxCount: Int): Int {
    if (maxCount <= 0 || abortCheck().asBoolean) return 0
    if (!agent.useBlock(chest) { agent.body.containerMenu != null || abortCheck().asBoolean }) return 0
    val menu = agent.body.containerMenu ?: return 0
    agent.standStill()
    var pulled = 0
    try {
        val slots = menu.slots.filter { !it.isPlayerInventory && it.item.`is`(item) }
        for (slot in slots) {
            if (abortCheck().asBoolean || agent.body.containerMenu !== menu) break
            val left = maxCount - pulled
            if (left <= 0 || freeInventorySlots() <= 0) break
            val count = slot.item.count
            if (count <= left) {
                val invBefore = agent.body.player.inventory.countItem(item)
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                pulled += (agent.body.player.inventory.countItem(item) - invBefore).coerceAtLeast(0)
            }
        }
        waitTicks(1)
    } finally {
        if (agent.body.containerMenu != null) agent.body.closeContainer()
    }
    return pulled
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.canPostProfitOrder(): Boolean {
    if (ticks < tradeRetryAt || ticks < orderPostRetryAt) return false
    if (senses.commands.market.postOrder == null) return false
    val economy = effectiveEconomy() ?: return false
    val cfg = options.economy.live.auction
    if (auctionBook.postedOrders.size >= cfg.maxPostedOrders) return false
    return auctionBook.proposeInputBuyOrder(
        economy = economy,
        candidates = ORDER_INPUT_CANDIDATES,
        reserveBalance = options.economy.reserveBalance,
        minMargin = cfg.minOrderPostMargin,
        maxPostedOrders = cfg.maxPostedOrders,
        exposure = options.economy.live.exposure,
        fairValue = marketCache.fairValue,
    )?.let { canAffordTeamExposure(it.inputItem, it.quantity * it.bidUnitPrice, economy.balance) } == true
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.postProfitOrder() {
    val economy = effectiveEconomy() ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    val cfg = options.economy.live.auction
    val proposal = auctionBook.proposeInputBuyOrder(
        economy = economy,
        candidates = ORDER_INPUT_CANDIDATES,
        reserveBalance = options.economy.reserveBalance,
        minMargin = cfg.minOrderPostMargin,
        maxPostedOrders = cfg.maxPostedOrders,
        exposure = options.economy.live.exposure,
        fairValue = marketCache.fairValue,
    )?.takeIf { canAffordTeamExposure(it.inputItem, it.quantity * it.bidUnitPrice, economy.balance) } ?: return
    val cmd = senses.commands.postOrder(proposal.inputItem, proposal.quantity, proposal.bidUnitPrice) ?: return
    senses.sendCommand(cmd)
    auctionBook.recordPostedOrder(proposal)
    ordersPosted++
    orderPostRetryAt = ticks + AUCTION_RETRY_TICKS
    waitTicks(2)
}
