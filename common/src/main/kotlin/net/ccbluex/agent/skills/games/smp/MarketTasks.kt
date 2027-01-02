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

import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuScanner
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.ProfitChains
import net.ccbluex.agent.skills.market.SaleChannel
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.market.scanMenu
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import java.util.EnumSet

private val TRADERS = EnumSet.of(Role.GENERAL, Role.TRADER)
private const val LIST_AUCTION = "ListingAuction"

private val Session.freeSlots: Int get() = agent.body.player.inventory.freeSlots

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val scanMarket = task(
    "ScanningMarket",
    roles = TRADERS,
    canUse = { economy?.let(trader.market::needsScan) == true },
) {
    val market = senses.commands.market
    val shopMenu = options.economy.shopMenu
    val auctions = scan(market.auction, shopMenu) { menu, page ->
        MenuScanner(shopMenu).listings(menu, ListingSource.AUCTION, page = page)
    }
    val orders = scan(market.orders, options.economy.orderMenu) { menu, page ->
        MenuScanner(options.economy.orderMenu).buyOrders(menu, page)
    }
    val quotes = scan(market.shop, shopMenu) { menu, _ -> MenuScanner(shopMenu).sellQuotes(menu) }
    trader.market.scanned(auctions, orders, quotes)
    1
}

/** @agent gemini-4-neon */
private suspend fun <T> Session.scan(
    command: String?,
    spec: MenuSpec,
    read: (ContainerMenu, Int) -> List<T>,
): List<T>? {
    if (command == null || abort.asBoolean) return null
    val result = agent.scanMenu({ senses.sendCommand(command) }, spec, abort = abort, read = read)
    return result.entries.takeIf { result.completed }
}

/**
 * Lists an auction that nobody buys again for less, or sells it at once.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val repriceAuction = task(
    "RepricingAuction",
    roles = TRADERS,
    canUse = { trader.nextRepricing() != null },
) {
    val (auction, price, isExpired) = trader.nextRepricing() ?: return@task 0
    val market = senses.commands.market
    val button = if (isExpired) options.economy.expiredButton else options.economy.auctionsButton
    val command = market.auctionManage ?: market.auction ?: return@task 0
    val returned = takeBack(auction.item, auction.quantity, command, button.takeIf { market.auctionManage == null })
    if (returned == 0) return@task 0
    trader.book.remove(auction)
    rest(LIST_AUCTION, options.economy.auctionCooldownTicks)
    if (price == null) return@task sell(auction.item, returned)
    val inventory = agent.body.player.inventory
    val slot = inventory.stacks.indexOfFirst { it.`is`(auction.item) && it.count == auction.quantity }
        .takeIf { it >= 0 } ?: inventory.slotOf(ItemMatch.of(auction.item))
    auction(slot, price * inventory.getItem(slot).count / auction.quantity)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val claimOrder = task(
    "ClaimingOrder",
    retryTicks = 30,
    roles = TRADERS,
    canUse = {
        trader.book.orders.isNotEmpty() && freeSlots > 2 &&
            (senses.commands.market.claimOrders != null || trader.filledOrders > 0)
    },
) {
    val order = trader.book.orders.first()
    val market = senses.commands.market
    val claimed = market.claimOrders?.let { withdraw(order.input, order.quantity, it) }
        ?: market.orders?.let { takeBack(order.input, order.quantity, it, options.economy.claimButton) }
        ?: return@task 0
    if (claimed == 0) return@task 0
    trader.book.claim(order)
    trader.filledOrders = (trader.filledOrders - 1).coerceAtLeast(0)
    record(Stat.ITEMS_BOUGHT, claimed)
    val chain = economy?.let { ProfitChains.bestChain(it, order.input, claimed, trader.doable(it)) }
    if (chain != null && process(chain.steps)) sellOrAuction(chain.output)
    1
}

private suspend fun Session.sellOrAuction(item: Item): Int {
    val count = carried(item)
    val sale = economy?.takeIf { trader.canAuction }?.let { Trading.auctionSale(it, item, count, options.economy) }
    val listed = sale?.listPrice?.let { auctionAll(item, it / count) } ?: 0
    return if (listed > 0) listed else sell(item, count)
}

private suspend fun Session.auctionAll(item: Item, unitPrice: Double): Int {
    val inventory = agent.body.player.inventory
    val slot = inventory.slotOf(ItemMatch.of(item))
    if (slot < 0) return 0
    rest(LIST_AUCTION, options.economy.auctionCooldownTicks)
    return auction(slot, unitPrice * inventory.getItem(slot).count)
}

/**
 * Buys something to sell it for more, processed or as it is.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val arbitrage = task(
    "Arbitrage",
    roles = TRADERS,
    canUse = { freeSlots > 2 && trader.bestDeal() != null },
) {
    val (listing, plan) = trader.bestDeal() ?: return@task 0
    if (!buy(listing)) return@task 0
    process(plan.steps)
    val made = carried(plan.output)
    val price = plan.sale.listPrice.takeIf { plan.sale.channel == SaleChannel.AUCTION_HOUSE }
    val sold = when {
        made == 0 -> 0
        price == null -> sell(plan.output, made)
        else -> auctionAll(plan.output, price / plan.produced)
    }
    if (sold > 0) 1 else 0
}

/**
 * Buys an auction far below its fair value, to list it again.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val snipeAuction = task(
    "SnipingAuction",
    roles = TRADERS,
    canUse = { freeSlots > 2 && trader.bestSnipe() != null },
) {
    val listing = trader.bestSnipe()?.listing ?: return@task 0
    if (!buy(listing)) return@task 0
    trader.boughtToSell(listing.stack.item, listing.price)
    1
}

/**
 * Fetches more of what an order still asks for from the chest.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val restockOrder = task(
    "RestockingOrder",
    retryTicks = 40,
    roles = TRADERS,
    canUse = {
        val chest = bases.teamChest
        chest != null && agent.body.level.getBlockState(chest).`is`(Blocks.CHEST) &&
            freeSlots > 0 && trader.orderToSupply() != null
    },
) {
    val order = trader.orderToSupply() ?: return@task 0
    val missing = trader.book.remaining(order) - carried(order.item)
    agent.atContainer(bases.teamChest ?: return@task 0, abort) { menu ->
        agent.withdrawStacks(menu, abort, missing) { it.item.item == order.item && it.item.count <= missing }
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val listAuction = task(LIST_AUCTION, roles = TRADERS, canUse = { trader.bestAuction() != null }) {
    val (slot, sale) = trader.bestAuction() ?: return@task 0
    val listed = auction(slot, sale.listPrice ?: return@task 0)
    if (listed > 0) rest(LIST_AUCTION, options.economy.auctionCooldownTicks)
    listed
}

/**
 * Sells what the bot harvested, after processing it where that pays. Farmers leave that to the traders of a team.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val sellGoods = task(
    "Trading",
    roles = EnumSet.of(Role.GENERAL, Role.TRADER, Role.FARMER),
    canUse = {
        val isForOthers = role == Role.FARMER && (bases.teamChest != null || farming.best() != null)
        !isForOthers && trader.bestSale() != null
    },
) {
    val sale = trader.bestSale() ?: return@task 0
    val output = if (process(sale.steps)) sale.output else sale.input
    sell(output, carried(output))
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val postOrder = task("PostingOrder", roles = TRADERS, canUse = { trader.orderToPost() != null }) {
    val order = trader.orderToPost() ?: return@task 0
    val command = senses.commands.postOrder(order.input, order.quantity, order.unitPrice) ?: return@task 0
    senses.sendCommand(command)
    trader.book.post(order)
    waitTicks(2)
    1
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val shop = task(
    "Shopping",
    roles = TRADERS,
    canUse = {
        val market = senses.commands.market
        (market.shop != null || market.auction != null) && nextPurchase() != null
    },
) {
    val listing = nextPurchase() ?: return@task 0
    if (buy(listing)) 1 else 0
}
