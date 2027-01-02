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

package net.ccbluex.agent.skills.market

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.world.item.Item

/**
 * Where a stack goes and what it brings: [revenue] is after the auction house's [fee].
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class Sale @JvmOverloads constructor(
    public val channel: SaleChannel,
    public val revenue: Double,
    public val order: BuyOrder? = null,
    public val listPrice: Double? = null,
    public val fee: Double = 0.0,
)

/**
 * What items are worth on a market.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public object Trading {
    @JvmStatic
    public fun directUnitPrice(economy: Economy, item: Item): Double = economy.sellQuotes
        .filter { it.item == item }
        .maxOfOrNull { it.unitPrice * economy.sellMultiplier(it.category) }
        ?.coerceAtLeast(0.0) ?: 0.0

    @JvmStatic
    public fun bestOrderFor(economy: Economy, item: Item, count: Int): BuyOrder? = economy.buyOrders
        .filter { it.item == item && it.remaining > 0 && it.unitPrice > 0.0 }
        .maxWithOrNull(compareBy({ it.unitPrice }, { minOf(count, it.remaining) }))

    /**
     * The best sale that pays at once: the highest order, with the rest sold to the server, or the server alone.
     */
    @JvmStatic
    public fun instantSale(economy: Economy, item: Item, count: Int): Sale {
        val direct = directUnitPrice(economy, item)
        val order = bestOrderFor(economy, item, count)?.takeIf { it.unitPrice > direct }
            ?: return Sale(SaleChannel.DIRECT_SELL, count * direct)
        val filled = minOf(count, order.remaining)
        return Sale(SaleChannel.BUY_ORDER, filled * order.unitPrice + (count - filled) * direct, order)
    }

    /**
     * A listing below the cheapest competitor; null when it earns too little over selling at once.
     */
    @JvmStatic
    @JvmOverloads
    public fun auctionSale(
        economy: Economy,
        item: Item,
        count: Int,
        options: EconomyOptions = EconomyOptions(),
    ): Sale? {
        val market = (economy.cheapestAuction(item) ?: return null).unitPrice * count
        val price = options.undercut(market)
        if (price < options.minAuctionPrice || price >= market) return null
        val fee = price * options.auctionTaxRate
        val instant = instantSale(economy, item, count).revenue
        if (price - fee <= instant || price - fee < instant * (1.0 + options.minAuctionPremium)) return null
        return Sale(SaleChannel.AUCTION_HOUSE, price - fee, listPrice = price, fee = fee)
    }

    @JvmStatic
    @JvmOverloads
    public fun bestPurchase(economy: Economy, match: ItemMatch, reserveBalance: Double = 0.0): Listing? =
        economy.listings
            .filter { it.isBuyable && it.price <= economy.balance - reserveBalance && match.matches(it.stack) }
            .minWithOrNull(compareBy({ it.unitPrice }, { it.price }))
}
