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
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.SaleChannel
import net.ccbluex.agent.skills.market.TradePlan
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.market.buyFromMenu
import net.ccbluex.agent.skills.market.depositToMenu
import net.ccbluex.agent.skills.market.fulfillOrderInMenu
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

private const val TRADE_RETRY_TICKS = 20L

private val IRON_BLOCK: Item = Item.of("iron_block")

internal val COMMODITIES: Set<Item> = setOf(
    Items.BAMBOO,
    Items.BAMBOO_BLOCK,
    Items.KELP,
    Items.DRIED_KELP,
    Items.DRIED_KELP_BLOCK,
    Items.SUGAR_CANE,
    Items.PAPER,
    Items.CACTUS,
    Items.WHEAT,
    Items.HAY_BLOCK,
    Items.BREAD,
    Items.MELON_SLICE,
    Items.PUMPKIN,
    Items.NETHER_WART,
    Items.CARROT,
    Items.POTATO,
    Items.BEETROOT,
    Items.COBBLESTONE,
    Items.RAW_IRON,
    Items.IRON_INGOT,
    IRON_BLOCK,
    Items.GOLD_INGOT,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.effectiveEconomy(): Economy? = senses.economy?.let { marketCache.view(it, ticks) }

/**
 * @agent gemini-4-neon
 */
internal fun Session.canFlipNow(): Boolean {
    if (ticks < tradeRetryAt) return false
    val economy = effectiveEconomy() ?: return false
    val market = senses.commands.market
    if (market.orders == null || (market.auction == null && market.shop == null)) return false
    return Trading.bestFlips(
        economy = economy,
        minMargin = options.economy.minFlipMargin,
        minProfit = options.economy.minFlipProfit,
        reserveBalance = options.economy.reserveBalance,
    ).isNotEmpty()
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.hasAuctionableInventory(): Boolean {
    if (ticks < tradeRetryAt || ticks < auctionRetryAt || !auctionBook.hasFreeSlot) return false
    val economy = effectiveEconomy() ?: return false
    if (senses.commands.sellAuction(1L) == null) return false
    return bestCarriedAuction(economy) != null
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.hasSellableInventory(): Boolean {
    if (ticks < tradeRetryAt) return false
    val economy = effectiveEconomy() ?: return false
    val market = senses.commands.market
    if (market.sell == null && market.orders == null) return false
    return bestCarriedChain(economy) != null || bestCarriedSale(economy) != null
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.wantsUpgradePurchase(): Boolean {
    if (ticks < tradeRetryAt) return false
    val economy = effectiveEconomy() ?: return false
    val market = senses.commands.market
    if (market.shop == null && market.auction == null) return false
    return nextPurchase(economy) != null
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.executeBestFlip() {
    val economy = effectiveEconomy() ?: return
    val flip = Trading.bestFlips(
        economy = economy,
        minMargin = options.economy.minFlipMargin,
        minProfit = options.economy.minFlipProfit,
        reserveBalance = options.economy.reserveBalance,
    ).firstOrNull() ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    if (!buyListing(flip.listing)) {
        marketCache.blacklistListing(flip.listing.id, ticks)
        val hasAlternative = Trading.bestFlips(
            economy = effectiveEconomy() ?: return,
            minMargin = options.economy.minFlipMargin,
            minProfit = options.economy.minFlipProfit,
            reserveBalance = options.economy.reserveBalance,
        ).isNotEmpty()
        if (!hasAlternative) tradeRetryAt = ticks + TRADE_RETRY_TICKS
        return
    }
    marketCache.markListingBought(flip.listing)
    val cappedQty = minOf(flip.quantity, auctionBook.remainingFor(flip.order))
    val delivered = deliverOrder(flip.order, cappedQty)
    if (delivered > 0) {
        marketCache.markOrderDelivered(flip.order, delivered)
        flipsExecuted++
        itemsSold += delivered
    } else {
        marketCache.blacklistOrder(flip.order.id, ticks)
        tradeRetryAt = ticks + TRADE_RETRY_TICKS
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.listBestAuction() {
    val economy = effectiveEconomy() ?: return
    val (slot, plan) = bestCarriedAuction(economy) ?: return
    val command = senses.commands.sellAuction(plan.listPrice) ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    val before = agent.body.player.inventory.getItem(slot).count
    agent.body.hold(slot)
    senses.sendCommand(command)
    waitTicks(2)
    agent.body.releaseHotbarSlot()
    val after = agent.body.player.inventory.getItem(slot).count
    val listed = (before - after).coerceAtLeast(0)
    if (listed > 0) {
        auctionBook.recordListed(plan.item, listed, plan.listPrice, ticks)
        auctionsListed++
        itemsSold += listed
        auctionRetryAt = ticks + options.economy.live.auctionCooldownTicks
    } else {
        auctionRetryAt = ticks + TRADE_RETRY_TICKS
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.sellBestInventory() {
    val economy = effectiveEconomy() ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    val chain = bestCarriedChain(economy)
    if (chain != null && chain.steps.isNotEmpty()) {
        val moved = executeChainSale(chain)
        if (moved > 0) {
            chainsExecuted++
            itemsSold += moved
            return
        }
    }
    val plan = bestCarriedSale(economy) ?: return
    val moved = when (plan) {
        is TradePlan.DirectSell -> directSell(plan.item, plan.quantity)
        is TradePlan.FulfillOrder -> deliverOrder(plan.order, plan.quantity).also {
            marketCache.markOrderDelivered(plan.order, it)
        }
        is TradePlan.ProcessAndSell -> executeProcessedSale(plan)
        else -> 0
    }
    if (moved > 0) itemsSold += moved else tradeRetryAt = ticks + TRADE_RETRY_TICKS
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.buyNextUpgrade() {
    val economy = effectiveEconomy() ?: return
    val purchase = nextPurchase(economy) ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    if (buyListing(purchase.listing)) {
        marketCache.markListingBought(purchase.listing)
        itemsBought += purchase.listing.stack.count
        if (purchase.reason.endsWith("restock")) restocksCompleted++
    } else {
        marketCache.blacklistListing(purchase.listing.id, ticks)
        tradeRetryAt = ticks + TRADE_RETRY_TICKS
    }
}

private suspend fun Session.executeProcessedSale(plan: TradePlan.ProcessAndSell): Int {
    val recipe = GridRecipes.of(plan.conversion.output).firstOrNull()
    val crafted = if (recipe != null) agent.craft(recipe, plan.batches) else 0
    if (crafted <= 0) {
        return directSell(plan.conversion.input, plan.batches * plan.conversion.inputCount)
    }
    val produced = crafted * plan.conversion.outputCount
    val order = plan.order
    return if (plan.channel == SaleChannel.BUY_ORDER && order != null) {
        deliverOrder(order, produced).also { marketCache.markOrderDelivered(order, it) }
    } else {
        directSell(plan.conversion.output, produced)
    }
}

private suspend fun Session.buyListing(listing: Listing): Boolean {
    val market = senses.commands.market
    val command = if (listing.source == ListingSource.AUCTION) market.auction ?: market.shop else market.shop
    if (command == null) return false
    marketCache.recordAttemptedListing(listing)
    val countBefore = agent.body.player.inventory.countItem(listing.stack.item)
    val category = listing.category?.let { MenuButton.ByName(it) }
    val target = MenuButton.ByItem(ItemMatch.of(listing.stack.item))
    val outcome = agent.buyFromMenu(
        openCommand = { senses.sendCommand(command) },
        category = category,
        target = target,
        spec = options.economy.shopMenu,
        abort = abortCheck(),
    )
    if (outcome !is MenuOutcome.Succeeded) return false
    val countAfter = agent.body.player.inventory.countItem(listing.stack.item)
    return countAfter > countBefore
}

internal suspend fun Session.directSell(item: Item, quantity: Int): Int {
    val sellCmd = senses.commands.market.sell ?: return 0
    val outcome = agent.depositToMenu(
        openCommand = { senses.sendCommand(sellCmd) },
        items = ItemMatch.of(item),
        maxCount = quantity,
        spec = options.economy.sellMenu,
        abort = abortCheck(),
    )
    return (outcome as? MenuOutcome.Succeeded)?.itemsMoved ?: 0
}

internal suspend fun Session.deliverOrder(order: BuyOrder, quantity: Int): Int {
    val ordersCmd = senses.commands.market.orders ?: return 0
    val capped = minOf(quantity, auctionBook.remainingFor(order))
    if (capped <= 0) return 0
    marketCache.recordAttemptedOrder(order)
    val outcome = agent.fulfillOrderInMenu(
        openCommand = { senses.sendCommand(ordersCmd) },
        orderTarget = MenuButton.ByItem(ItemMatch.of(order.item)),
        items = ItemMatch.of(order.item),
        maxCount = capped,
        spec = options.economy.orderMenu,
        abort = abortCheck(),
    )
    val moved = (outcome as? MenuOutcome.Succeeded)?.itemsMoved ?: 0
    if (moved > 0) auctionBook.recordOrderDelivery(order, moved)
    return moved
}

private fun Session.bestCarriedAuction(economy: Economy): Pair<Int, TradePlan.ListAuction>? {
    val inventory = agent.body.player.inventory
    val live = options.economy.live
    var bestSlot = -1
    var bestPlan: TradePlan.ListAuction? = null
    for (slot in 0 until Inventory.INVENTORY_SIZE) {
        val stack = inventory.getItem(slot)
        if (stack.isEmpty) continue
        val eligible = stack.item in COMMODITIES ||
            (Stash.isValuable(stack, senses) && Stash.shouldStash(stack, slot, inventory, senses))
        if (!eligible) continue
        val plan = Trading.bestAuctionListing(
            economy = economy,
            item = stack.item,
            quantity = stack.count,
            taxRate = live.auctionTaxRate,
            undercutRatio = live.auctionUndercutRatio,
            minPremiumOverDirect = live.minAuctionPremium,
            minListPrice = live.minAuctionPrice,
        ) ?: continue
        if (bestPlan == null || plan.expectedNetRevenue > bestPlan.expectedNetRevenue) {
            bestSlot = slot
            bestPlan = plan
        }
    }
    return bestPlan?.let { bestSlot to it }
}

private fun Session.bestCarriedSale(economy: Economy): TradePlan? {
    val holdForAuction = !auctionBook.hasFreeSlot &&
        senses.commands.sellAuction(1L) != null &&
        freeInventorySlots() > 2
    val live = options.economy.live
    return carriedCommodityCounts().entries
        .asSequence()
        .filter { (item, count) ->
            !holdForAuction || Trading.bestAuctionListing(
                economy = economy,
                item = item,
                quantity = minOf(count, 64),
                taxRate = live.auctionTaxRate,
                undercutRatio = live.auctionUndercutRatio,
                minPremiumOverDirect = live.minAuctionPremium,
                minListPrice = live.minAuctionPrice,
            ) == null
        }
        .mapNotNull { (item, count) -> Trading.bestSalePlan(economy, item, count) }
        .maxByOrNull { expectedValue(it) }
}

internal fun Session.carriedCommodityCounts(): Map<Item, Int> {
    val inventory = agent.body.player.inventory
    val counts = LinkedHashMap<Item, Int>()
    for (slot in 0 until Inventory.INVENTORY_SIZE) {
        val stack = inventory.getItem(slot)
        if (!stack.isEmpty && !Stash.isValuable(stack, senses) && stack.item in COMMODITIES) {
            counts.merge(stack.item, stack.count, Int::plus)
        }
    }
    return counts
}

private fun Session.nextPurchase(economy: Economy): TradePlan.Buy? {
    var effectiveRestock = if (options.mode == Mode.LIFESTEAL) {
        restock.copy(minTotems = maxOf(restock.minTotems, 2))
    } else {
        restock
    }
    if (partyOptions.role == Role.TRADER && sharedTeamChest() != null && !sharedConsumablesSatisfied) {
        val t = partyOptions.sharedConsumables
        effectiveRestock = effectiveRestock.copy(
            enabled = true,
            minTotems = maxOf(effectiveRestock.minTotems, 1 + t.minTotems),
            minEnderPearls = maxOf(effectiveRestock.minEnderPearls, 2 + t.minEnderPearls),
            minFuel = maxOf(effectiveRestock.minFuel, 4 + t.minFuel),
        )
    }
    return Restock.nextPurchase(
        inventory = agent.body.player.inventory,
        economy = economy,
        reserveBalance = options.economy.reserveBalance,
        options = effectiveRestock,
    )
}

private fun expectedValue(plan: TradePlan): Double = when (plan) {
    is TradePlan.DirectSell -> plan.expectedRevenue
    is TradePlan.FulfillOrder -> plan.expectedRevenue
    is TradePlan.ProcessAndSell -> plan.expectedNetProfit
    is TradePlan.Flip -> plan.expectedProfit
    is TradePlan.ListAuction -> plan.expectedNetRevenue
    is TradePlan.Buy -> 0.0
}
