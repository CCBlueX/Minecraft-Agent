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
import kotlin.math.floor

/**
 * Profit-driven market decisions over an [Economy]: compares direct sales with category multipliers, open buy orders
 * with finite depth, raw-versus-processed margins, arbitrage flips and buy-versus-mine trade-offs.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object Trading {

    /**
     * Effective direct-sale unit price of [item] after its category multiplier; 0 when no sell quote exists.
     */
    @JvmStatic
    public fun directUnitPrice(economy: Economy, item: Item): Double = economy.sellQuotes
        .asSequence()
        .filter { it.item == item && it.unitPrice > 0.0 }
        .maxOfOrNull { it.unitPrice * economy.sellMultiplier(it.category).coerceAtLeast(0.0) }
        ?: 0.0

    /**
     * Open buy order for [item] that yields the highest total payout for up to [count] items; null when none is open.
     */
    @JvmStatic
    public fun bestOrderFor(economy: Economy, item: Item, count: Int): BuyOrder? {
        if (count <= 0) return null
        return economy.buyOrders
            .asSequence()
            .filter { it.item == item && it.remaining > 0 && it.unitPrice > 0.0 }
            .maxWithOrNull(compareBy<BuyOrder> { it.unitPrice }.thenBy { minOf(count, it.remaining) })
    }

    /**
     * Highest-net-profit way to liquidate [count] of [item]: direct sale, open buy order, or processing through a
     * known [Conversion] before selling. Returns null when nothing pays for [item].
     */
    @JvmStatic
    public fun bestSalePlan(economy: Economy, item: Item, count: Int): TradePlan? {
        if (count <= 0) return null
        val directUnit = directUnitPrice(economy, item)
        val rawOrder = bestOrderFor(economy, item, count)
        val rawPlan = rawSalePlan(item, count, directUnit, rawOrder)
        val rawValue = totalRawValue(count, directUnit, rawOrder)
        val processedPlan = bestProcessedPlan(economy, item, count, directUnit, rawOrder)
        return when {
            processedPlan != null && processedPlan.expectedNetProfit > rawValue -> processedPlan
            else -> rawPlan
        }
    }

    /**
     * Profitable shop-or-auction flips into open buy orders, sorted by net profit descending, keeping [reserveBalance]
     * untouched.
     */
    @JvmStatic
    @JvmOverloads
    public fun bestFlips(
        economy: Economy,
        minMargin: Double = 0.15,
        minProfit: Double = 10.0,
        reserveBalance: Double = 0.0,
    ): List<TradePlan.Flip> {
        val spendable = (economy.balance - reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0) return emptyList()
        return economy.listings.mapNotNull { listing ->
            evaluateFlip(economy, listing, spendable, minMargin, minProfit)
        }.sortedWith(
            compareByDescending<TradePlan.Flip> { it.expectedProfit }
                .thenByDescending { it.expectedProfit / it.listing.price },
        )
    }

    /**
     * Cheapest affordable primary-currency listing matching [match] while keeping [reserveBalance]; null when none fits.
     */
    @JvmStatic
    @JvmOverloads
    public fun bestPurchase(
        economy: Economy,
        match: ItemMatch,
        reserveBalance: Double = 0.0,
        reason: String = "upgrade",
    ): TradePlan.Buy? {
        val spendable = (economy.balance - reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0) return null
        val listing = economy.listings
            .asSequence()
            .filter { !it.secondaryCurrency && !it.stack.isEmpty && it.price > 0.0 && it.price <= spendable }
            .filter { match.matches(it.stack) }
            .minWithOrNull(compareBy<Listing> { it.price / it.stack.count }.thenBy { it.price })
            ?: return null
        return TradePlan.Buy(listing, reason)
    }

    /**
     * Returns a buy plan when purchasing [match] is cheaper than spending [miningSeconds] away from an activity that
     * earns [earningRatePerSecond], while respecting [reserveBalance].
     */
    @JvmStatic
    @JvmOverloads
    public fun shouldBuyInsteadOfMine(
        economy: Economy,
        match: ItemMatch,
        miningSeconds: Double,
        earningRatePerSecond: Double,
        reserveBalance: Double = 0.0,
    ): TradePlan.Buy? {
        if (miningSeconds <= 0.0 || earningRatePerSecond <= 0.0) return null
        val purchase = bestPurchase(economy, match, reserveBalance, "faster than mining") ?: return null
        val opportunityCost = miningSeconds * earningRatePerSecond
        return purchase.takeIf { it.listing.price < opportunityCost }
    }

    /**
     * Evaluates multi-hop crafting and smelting chains starting from [count] of [item] via [ProfitChains.bestChain].
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public fun bestChainPlan(
        economy: Economy,
        item: Item,
        count: Int,
        maxDepth: Int = 3,
        preferThroughput: Boolean = false,
    ): ChainPlan? = ProfitChains.bestChain(
        economy = economy,
        item = item,
        count = count,
        maxDepth = maxDepth,
        preferThroughput = preferThroughput,
    )

    /**
     * Links underpriced raw-material listings into multi-step [ProfitChains] conversions and liquidation across
     * `/orders`, `/sell` and `/ah`, ranked by net `$/min`.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public fun bestChainArbitrage(
        economy: Economy,
        options: ArbitrageOptions = ArbitrageOptions(),
        fairValue: FairValueTracker? = null,
        ownerName: String = "",
    ): List<ChainArbitragePlan> = ChainArbitrage.bestChainArbitrage(
        economy = economy,
        options = options,
        fairValue = fairValue,
        ownerName = ownerName,
    )

    /**
     * Picks the highest-`$/min` opportunity between direct same-item flips and cross-item processing spread arbitrage.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public fun bestArbitrageOpportunity(
        economy: Economy,
        options: ArbitrageOptions = ArbitrageOptions(),
        fairValue: FairValueTracker? = null,
        ownerName: String = "",
    ): ArbitrageChoice? = ChainArbitrage.bestOpportunity(
        economy = economy,
        options = options,
        fairValue = fairValue,
        ownerName = ownerName,
    )

    /**
     * Picks the crop from [candidates] with the highest expected value per harvest given current multipliers, open
     * buy orders and profitable conversions.
     */
    @JvmStatic
    @JvmOverloads
    public fun bestCropToFarm(
        economy: Economy,
        candidates: Collection<Item>,
        yieldPerHarvest: Map<Item, Double> = emptyMap(),
    ): Item? = candidates.maxByOrNull { item ->
        val probeCount = 64
        val plan = bestSalePlan(economy, item, probeCount)
        val unitValue = when (plan) {
            is TradePlan.DirectSell -> plan.unitPrice
            is TradePlan.FulfillOrder -> plan.expectedRevenue / plan.quantity
            is TradePlan.ProcessAndSell -> plan.expectedNetProfit / (plan.batches * plan.conversion.inputCount)
            else -> 0.0
        }
        unitValue * (yieldPerHarvest[item] ?: 1.0)
    }

    /**
     * Computes a safe undercut auction listing for [quantity] of [item] when active primary-currency auction listings
     * trade significantly above direct sale and instant buy orders after deducting [taxRate]; null when instant sale
     * is better or no auction benchmark exists.
     */
    @JvmStatic
    @JvmOverloads
    public fun bestAuctionListing(
        economy: Economy,
        item: Item,
        quantity: Int,
        taxRate: Double = 0.05,
        undercutRatio: Double = 0.05,
        minPremiumOverDirect: Double = 0.25,
        minListPrice: Double = 100.0,
    ): TradePlan.ListAuction? {
        if (quantity <= 0) return null
        val cheapestUnit = economy.listings
            .asSequence()
            .filter {
                it.source == ListingSource.AUCTION && !it.secondaryCurrency &&
                    !it.stack.isEmpty && it.stack.item == item && it.price > 0.0
            }
            .minOfOrNull { it.price / it.stack.count }
            ?: return null
        val clampedTax = taxRate.coerceIn(0.0, 0.9)
        val clampedUndercut = undercutRatio.coerceIn(0.0, 0.5)
        val marketTotal = cheapestUnit * quantity
        val rawTarget = floor(marketTotal * (1.0 - clampedUndercut)).coerceAtLeast(1.0)
        val listPrice = if (rawTarget >= marketTotal) floor(marketTotal - 1.0).coerceAtLeast(1.0) else rawTarget
        if (listPrice < minListPrice || listPrice >= marketTotal) return null
        val netRevenue = listPrice * (1.0 - clampedTax)
        val directAlternative = totalRawValue(
            count = quantity,
            directUnit = directUnitPrice(economy, item),
            order = bestOrderFor(economy, item, quantity),
        )
        val required = directAlternative * (1.0 + minPremiumOverDirect.coerceAtLeast(0.0))
        if (netRevenue <= directAlternative || netRevenue < required) return null
        return TradePlan.ListAuction(
            item = item,
            quantity = quantity,
            listPrice = listPrice,
            expectedNetRevenue = netRevenue,
            directAlternative = directAlternative,
            marketUnitPrice = cheapestUnit,
            taxRate = clampedTax,
        )
    }

    private fun rawSalePlan(
        item: Item,
        count: Int,
        directUnit: Double,
        order: BuyOrder?,
    ): TradePlan? {
        if (order != null && order.unitPrice > directUnit) {
            val qty = minOf(count, order.remaining)
            val revenue = qty * order.unitPrice
            val margin = qty * (order.unitPrice - directUnit)
            return TradePlan.FulfillOrder(order, qty, revenue, margin)
        }
        if (directUnit <= 0.0) return null
        return TradePlan.DirectSell(item, count, directUnit, count * directUnit)
    }

    private fun totalRawValue(count: Int, directUnit: Double, order: BuyOrder?): Double {
        if (order == null || order.unitPrice <= directUnit) return count * directUnit
        val filled = minOf(count, order.remaining)
        return filled * order.unitPrice + (count - filled) * directUnit
    }

    private fun bestProcessedPlan(
        economy: Economy,
        item: Item,
        count: Int,
        rawDirectUnit: Double,
        rawOrder: BuyOrder?,
    ): TradePlan.ProcessAndSell? = economy.conversions
        .asSequence()
        .filter { it.input == item && it.inputCount > 0 && it.outputCount > 0 && count >= it.inputCount }
        .mapNotNull { conversion -> evaluateConversion(economy, conversion, count, rawDirectUnit, rawOrder) }
        .maxByOrNull { it.expectedNetProfit }

    private fun evaluateConversion(
        economy: Economy,
        conversion: Conversion,
        count: Int,
        rawDirectUnit: Double,
        rawOrder: BuyOrder?,
    ): TradePlan.ProcessAndSell? {
        val batches = count / conversion.inputCount
        val consumed = batches * conversion.inputCount
        val produced = batches * conversion.outputCount
        val outDirect = directUnitPrice(economy, conversion.output)
        val outOrder = bestOrderFor(economy, conversion.output, produced)
        val directGross = produced * outDirect
        val orderFill = outOrder?.let { minOf(produced, it.remaining) } ?: 0
        val orderGross = if (outOrder != null && outOrder.unitPrice > outDirect) {
            orderFill * outOrder.unitPrice + (produced - orderFill) * outDirect
        } else {
            -1.0
        }
        val useOrder = orderGross > directGross && outOrder != null
        val gross = if (useOrder) orderGross else directGross
        val net = gross - batches * conversion.processingCost
        val rawEquivalent = totalRawValue(consumed, rawDirectUnit, rawOrder)
        if (net <= 0.0 || net <= rawEquivalent) return null
        return TradePlan.ProcessAndSell(
            conversion = conversion,
            batches = batches,
            channel = if (useOrder) SaleChannel.BUY_ORDER else SaleChannel.DIRECT_SELL,
            expectedNetProfit = net,
            rawAlternative = rawEquivalent,
            order = if (useOrder) outOrder else null,
        )
    }

    private fun evaluateFlip(
        economy: Economy,
        listing: Listing,
        spendable: Double,
        minMargin: Double,
        minProfit: Double,
    ): TradePlan.Flip? {
        if (listing.secondaryCurrency || listing.stack.isEmpty) return null
        if (listing.price <= 0.0 || listing.price > spendable) return null
        val order = bestOrderFor(economy, listing.stack.item, listing.stack.count) ?: return null
        val qty = minOf(listing.stack.count, order.remaining)
        val remainder = listing.stack.count - qty
        val revenue = qty * order.unitPrice + remainder * directUnitPrice(economy, listing.stack.item)
        val profit = revenue - listing.price
        val margin = profit / listing.price
        if (qty <= 0 || profit < minProfit || margin < minMargin) return null
        return TradePlan.Flip(listing, order, qty, profit)
    }
}
