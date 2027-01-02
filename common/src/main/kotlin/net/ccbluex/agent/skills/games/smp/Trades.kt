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

import net.ccbluex.agent.math.copy
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.craft.smelt
import net.ccbluex.agent.skills.games.skywars.release
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.ConversionStep
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.ProcessingKind
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.market.buyFromMenu
import net.ccbluex.agent.skills.market.clickMenuSteps
import net.ccbluex.agent.skills.market.depositToMenu
import net.ccbluex.agent.skills.market.fulfillOrderInMenu
import net.ccbluex.agent.skills.market.withdrawFromMenu
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.item.Item

/**
 * Buys [listing] unless a teammate is at it; one that cannot be bought is left alone for a while.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.buy(listing: Listing): Boolean {
    val market = senses.commands.market
    val isAuction = listing.source == ListingSource.AUCTION
    val command = if (isAuction) market.auction else market.shop
    if (command == null) {
        trader.market.block(listing.id)
        return false
    }
    val item = ItemMatch.of(listing.stack.item)
    if (isAuction && config.ledger?.claim(listing, name, marketTicks) == false) return false
    trader.market.attempt(listing.id)
    val before = carried(listing.stack.item)
    agent.buyFromMenu(
        openCommand = { senses.sendCommand(command) },
        category = listing.category?.let(MenuButton::ByName),
        target = if (isAuction) {
            MenuButton.ByListing(item, listing.price, listing.seller, listing.stack.count, listing.secondaryCurrency)
        } else {
            MenuButton.ByItem(item)
        },
        spec = options.economy.shopMenu,
        abort = abort,
    )
    val bought = carried(listing.stack.item) - before
    if (bought > 0) {
        trader.market.bought(listing)
        record(Stat.ITEMS_BOUGHT, bought)
    } else {
        config.ledger?.release(listing)
        trader.market.block(listing.id)
    }
    return bought > 0
}

/**
 * @agent claude-opus-5-6
 */
internal fun Session.carried(item: Item): Int = agent.body.player.inventory.countItem(item)

/**
 * Sells up to [count] of [item] at once, to the best order or the server, and returns how many it sold.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.sell(item: Item, count: Int): Int {
    val order = economy?.let { Trading.instantSale(it, item, count).order }
    val sold = if (order != null && senses.commands.market.orders != null) {
        deliver(order, count)
    } else {
        sellToServer(item, count)
    }
    record(Stat.ITEMS_SOLD, sold)
    return sold
}

private suspend fun Session.sellToServer(item: Item, count: Int): Int {
    val command = senses.commands.market.sell ?: return 0
    val outcome = agent.depositToMenu(
        openCommand = { senses.sendCommand(command) },
        maxCount = count,
        spec = options.economy.sellMenu,
        abort = abort,
    ) { it.item.item == item }
    return (outcome as? MenuOutcome.Succeeded)?.itemsMoved ?: 0
}

private suspend fun Session.deliver(order: BuyOrder, count: Int): Int {
    val command = senses.commands.market.orders ?: return 0
    trader.market.attempt(order.id)
    val outcome = agent.fulfillOrderInMenu(
        openCommand = { senses.sendCommand(command) },
        order = MenuButton.ByItem(ItemMatch.of(order.item)),
        maxCount = minOf(count, trader.book.remaining(order)),
        spec = options.economy.orderMenu,
        abort = abort,
    ) { it.item.item == order.item }
    val delivered = (outcome as? MenuOutcome.Succeeded)?.itemsMoved ?: 0
    if (delivered > 0) {
        trader.book.delivered(order, delivered)
        trader.market.delivered(order, delivered)
    } else {
        trader.market.block(order.id)
    }
    return delivered
}

/**
 * Puts the stack in [slot] up for auction at [price] and returns its size, 0 when the server did not take it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.auction(slot: Int, price: Double): Int {
    val command = senses.commands.sellAuction(price) ?: return 0
    val inventory = agent.body.player.inventory
    val stack = inventory.getItem(slot).copy()
    val held = agent.body.hold(slot)
    senses.sendCommand(command)
    waitTicks(2)
    agent.body.releaseHotbarSlot()
    val remaining = inventory.getItem(held).takeIf { it.`is`(stack.item) }?.count ?: 0
    val listed = stack.count - remaining
    if (listed <= 0) return 0
    trader.book.list(stack.item, listed, price, ticks)
    trader.forgetCost(stack.item)
    record(Stat.AUCTIONS_LISTED)
    record(Stat.ITEMS_SOLD, listed)
    return listed
}

/**
 * Takes an auction or a filled order of [item] back: from the menu of [command], through [button] when it has one.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.takeBack(item: Item, count: Int, command: String, button: MenuButton?): Int {
    val before = carried(item)
    val spec = options.economy.shopMenu.copy(confirm = null)
    val steps = listOfNotNull(button, MenuButton.ByItem(ItemMatch.of(item)))
    agent.clickMenuSteps({ senses.sendCommand(command) }, steps, spec, abort)
    waitTicks(1)
    val clicked = carried(item) - before
    return if (clicked > 0 || button != null) clicked.coerceAtLeast(0) else withdraw(item, count, command)
}

/**
 * Takes up to [count] of [item] out of the menu [command] opens.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.withdraw(item: Item, count: Int, command: String): Int {
    val before = carried(item)
    val spec = options.economy.orderMenu.copy(confirm = null)
    agent.withdrawFromMenu({ senses.sendCommand(command) }, count, spec, abort) { it.item.item == item }
    waitTicks(1)
    return (carried(item) - before).coerceAtLeast(0)
}

/**
 * Processes all the carried input of each of [steps]; false when one did not work.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.process(steps: List<ConversionStep>): Boolean = steps.all { step ->
    val conversion = step.conversion
    val batches = carried(conversion.input) / conversion.inputCount
    val inputs = batches * conversion.inputCount
    val made = when {
        batches == 0 || abort.asBoolean -> 0
        step.kind == ProcessingKind.SMOKE -> dryKelp(inputs)
        step.kind == ProcessingKind.SMELT -> agent.smelt(setOf(conversion.input), inputs, SMELT_FUELS)
        else -> GridRecipes.of(conversion.output).firstOrNull()?.let { agent.craft(it, batches) } ?: 0
    }
    made > 0
}
