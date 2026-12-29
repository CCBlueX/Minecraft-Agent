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

import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.market.BuyOrderProposal
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.MarketExposure
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.ProfitChains
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.market.clickMenuSteps
import net.ccbluex.agent.skills.market.withdrawFromMenu
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.item.Item

private const val POSTED_CLAIM_RETRY_TICKS = 30L

/**
 * Closed-loop lifecycle for self-posted raw-input buy orders: claims filled inputs from the order-claim GUI,
 * converts them through [ProfitChains] into finished goods, and relists on `/ah` (or sells via the best exit).
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsPostedOrderClaim(): Boolean {
    if (ticks < postedClaimRetryAt || ticks < tradeRetryAt || freeInventorySlots() <= 2) return false
    if (auctionBook.postedOrders.isEmpty()) return false
    val market = senses.commands.market
    if (market.claimOrders == null && market.orders == null) return false
    return pendingPostedClaims > 0 || market.claimOrders != null
}

/**
 * Claims one filled posted raw-input order, processes the claimed materials into finished goods, and lists or sells
 * the finished output to complete the closed-loop capital cycle.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.claimAndProcessPostedOrder() {
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    val proposal = auctionBook.postedOrders.firstOrNull() ?: return
    val claimed = claimFilledInput(proposal)
    if (claimed <= 0) {
        postedClaimRetryAt = ticks + POSTED_CLAIM_RETRY_TICKS
        return
    }
    auctionBook.markPostedOrderClaimed(proposal.inputItem)
    if (pendingPostedClaims > 0) pendingPostedClaims--
    itemsBought += claimed
    val economy = effectiveEconomy() ?: return
    val produced = processClaimedInput(economy, proposal, claimed)
    if (produced <= 0) {
        postedClaimRetryAt = ticks + POSTED_CLAIM_RETRY_TICKS
        return
    }
    val sold = relistOrSellProcessed(economy, proposal, produced)
    if (sold > 0) {
        chainsExecuted++
        itemsSold += sold
        checkpointOnSale()
    }
}

private suspend fun Session.claimFilledInput(proposal: BuyOrderProposal): Int {
    val market = senses.commands.market
    val claimCmd = market.claimOrders
    val openCmd = claimCmd ?: market.orders ?: return 0
    val before = agent.body.player.inventory.countItem(proposal.inputItem)
    val spec = options.economy.orderMenu.copy(confirm = null)
    val outcome = if (claimCmd != null) {
        agent.withdrawFromMenu(
            openCommand = { senses.sendCommand(claimCmd) },
            items = ItemMatch.of(proposal.inputItem),
            maxCount = proposal.quantity,
            spec = spec,
            abort = abortCheck(),
        )
    } else {
        val steps = listOf(
            options.economy.live.auction.claimOrdersButton,
            MenuButton.ByItem(ItemMatch.of(proposal.inputItem)),
        )
        agent.clickMenuSteps(
            openCommand = { senses.sendCommand(openCmd) },
            steps = steps,
            spec = spec,
            abort = abortCheck(),
        )
    }
    if (outcome is MenuOutcome.Succeeded) waitTicks(1)
    return (agent.body.player.inventory.countItem(proposal.inputItem) - before).coerceAtLeast(0)
}

private suspend fun Session.processClaimedInput(
    economy: Economy,
    proposal: BuyOrderProposal,
    claimed: Int,
): Int {
    val executable = ProfitChains.catalogFor(economy).filter { canExecuteStep(it) }
    val chain = ProfitChains.bestChain(economy, proposal.inputItem, claimed, steps = executable)
        ?.takeIf { it.steps.isNotEmpty() }
        ?: return 0
    for (step in chain.steps) {
        if (abortCheck().asBoolean) return 0
        val available = agent.body.player.inventory.countItem(step.conversion.input)
        val batches = available / step.conversion.inputCount.coerceAtLeast(1)
        if (batches <= 0) break
        if (executeConversionStep(step, batches) <= 0) break
    }
    return agent.body.player.inventory.countItem(chain.output)
}

private suspend fun Session.relistOrSellProcessed(
    economy: Economy,
    proposal: BuyOrderProposal,
    produced: Int,
): Int {
    val output = proposal.outputItem
    val live = options.economy.live
    val auctionPlan = if (auctionBook.hasFreeSlot && senses.commands.sellAuction(1L) != null) {
        Trading.bestAuctionListing(
            economy = economy,
            item = output,
            quantity = produced,
            taxRate = live.auctionTaxRate,
            undercutRatio = live.auctionUndercutRatio,
            minPremiumOverDirect = live.minAuctionPremium,
            minListPrice = live.minAuctionPrice,
        )
    } else {
        null
    }
    if (auctionPlan != null) {
        val cmd = senses.commands.sellAuction(auctionPlan.listPrice)
        val slot = agent.body.player.inventory.slotOf(ItemMatch.of(output))
        if (cmd != null && slot >= 0) {
            val before = agent.body.player.inventory.getItem(slot).count
            agent.body.hold(slot)
            senses.sendCommand(cmd)
            waitTicks(2)
            agent.body.releaseHotbarSlot()
            val listed = (before - agent.body.player.inventory.getItem(slot).count).coerceAtLeast(0)
            if (listed > 0) {
                auctionBook.recordListed(output, listed, auctionPlan.listPrice, ticks)
                auctionsListed++
                auctionRetryAt = ticks + live.auctionCooldownTicks
                return listed
            }
        }
    }
    val order = Trading.bestOrderFor(economy, output, produced)
    val directUnit = Trading.directUnitPrice(economy, output)
    return if (order != null && order.unitPrice > directUnit && senses.commands.market.orders != null) {
        deliverOrder(order, minOf(produced, auctionBook.remainingFor(order))).also {
            marketCache.markOrderDelivered(order, it)
        }
    } else if (senses.commands.market.sell != null) {
        directSell(output, produced)
    } else {
        0
    }
}

/**
 * Publishes this session's cash balance and active commitments into the shared [PartyMarketLedger], when attached.
 *
 * @agent gemini-4-neon
 */
internal fun Session.syncMarketLedger() {
    val ledger = marketLedger ?: return
    val cash = effectiveEconomy()?.balance ?: 0.0
    ledger.reportMemberState(auctionBook.ownerName, cash, auctionBook, snipedCostByItem)
}

internal fun Session.effectiveCommittedByItem(): Map<Item, Double> =
    marketLedger?.teamCommittedByItem() ?: MarketExposure.committedByItem(auctionBook)

internal fun Session.canAffordTeamExposure(item: Item, spend: Double, cashBalance: Double): Boolean {
    val ledger = marketLedger ?: return true
    val budget = ledger.availableTeamBudgetFor(
        memberName = auctionBook.ownerName,
        item = item,
        ownCashBalance = cashBalance,
        reserveBalance = options.economy.reserveBalance,
        limits = options.economy.live.exposure,
    )
    return spend <= budget + 1.0E-6
}
