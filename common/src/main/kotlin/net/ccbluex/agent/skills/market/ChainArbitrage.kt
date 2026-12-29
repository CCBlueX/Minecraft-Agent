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
import net.ccbluex.agent.world.item.Item
import kotlin.math.floor

/**
 * Cross-item spread arbitrage planner: links underpriced raw-material `/ah` or `/shop` listings directly into
 * multi-step [ProfitChains] crafting/smelting/smoking conversions and evaluates liquidation across `/orders`,
 * multiplier-scaled `/sell`, and undercut `/ah`, deducting purchase cost, AH fees, fuel costs and processing ticks
 * to rank opportunities by net `$/min` against direct flips.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object ChainArbitrage {

    private const val TICKS_PER_MINUTE = 1200.0
    private const val BUY_OVERHEAD_TICKS = 25
    private const val DIRECT_SELL_TICKS = 20
    private const val ORDER_SELL_TICKS = 25
    private const val AUCTION_LIST_TICKS = 40
    private const val DIRECT_FLIP_TICKS = BUY_OVERHEAD_TICKS + ORDER_SELL_TICKS

    /**
     * Finds all profitable cross-item buy -> process -> sell opportunities in [economy], ranked by net `$/min`
     * descending (tie-broken by total net profit).
     */
    @JvmStatic
    @JvmOverloads
    public fun bestChainArbitrage(
        economy: Economy,
        options: ArbitrageOptions = ArbitrageOptions(),
        steps: List<ConversionStep> = ProfitChains.catalogFor(economy),
        fairValue: FairValueTracker? = null,
        ownerName: String = "",
    ): List<ChainArbitragePlan> {
        val spendable = (economy.balance - options.reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0 || steps.isEmpty()) return emptyList()
        val byInput = steps.groupBy { it.conversion.input }
        val ctx = SearchContext(economy, options, byInput, fairValue, ownerName)
        return economy.listings
            .mapNotNull { listing -> bestPlanForListing(ctx, listing, spendable) }
            .sortedWith(
                compareByDescending<ChainArbitragePlan> { it.economics.profitPerMinute }
                    .thenByDescending { it.economics.expectedNetProfit },
            )
    }

    /**
     * Compares the top cross-item spread arbitrage plan against the top direct same-item flip on net `$/min` (and
     * net profit on tie), returning the winner or null when no opportunity meets [options].
     */
    @JvmStatic
    @JvmOverloads
    public fun bestOpportunity(
        economy: Economy,
        options: ArbitrageOptions = ArbitrageOptions(),
        steps: List<ConversionStep> = ProfitChains.catalogFor(economy),
        fairValue: FairValueTracker? = null,
        ownerName: String = "",
    ): ArbitrageChoice? {
        val bestFlip = Trading.bestFlips(
            economy = economy,
            minMargin = options.minMargin,
            minProfit = options.minProfit,
            reserveBalance = options.reserveBalance,
        ).firstOrNull()?.let { flip ->
            val perMin = flip.expectedProfit / (DIRECT_FLIP_TICKS / TICKS_PER_MINUTE)
            ArbitrageChoice.DirectFlip(flip, perMin)
        }
        val bestChain = bestChainArbitrage(economy, options, steps, fairValue, ownerName)
            .firstOrNull()
            ?.let(ArbitrageChoice::ChainSpread)
        return when {
            bestFlip == null -> bestChain
            bestChain == null -> bestFlip
            bestChain.profitPerMinute > bestFlip.profitPerMinute -> bestChain
            bestChain.profitPerMinute == bestFlip.profitPerMinute &&
                bestChain.expectedNetProfit > bestFlip.expectedNetProfit -> bestChain
            else -> bestFlip
        }
    }

    private fun bestPlanForListing(
        ctx: SearchContext,
        listing: Listing,
        spendable: Double,
    ): ChainArbitragePlan? {
        if (!isEligibleListing(listing, spendable, ctx.ownerName, ctx.fairValue)) return null
        val rootItem = listing.stack.item
        val candidates = ArrayList<ChainArbitragePlan>()
        search(
            ctx = ctx,
            listing = listing,
            cursor = Cursor(rootItem, listing.stack.count, emptyList(), setOf(rootItem), 0.0, 0),
            out = candidates,
        )
        return candidates.maxWithOrNull(
            compareBy<ChainArbitragePlan> { it.economics.profitPerMinute }
                .thenBy { it.economics.expectedNetProfit },
        )
    }

    private fun isEligibleListing(
        listing: Listing,
        spendable: Double,
        ownerName: String,
        fairValue: FairValueTracker?,
    ): Boolean {
        if (listing.secondaryCurrency || listing.stack.isEmpty) return false
        if (listing.price <= 0.0 || listing.price > spendable) return false
        if (ownerName.isNotEmpty() && listing.seller.equals(ownerName, ignoreCase = true)) return false
        return fairValue?.isListingOverpriced(listing) != true
    }

    private fun search(
        ctx: SearchContext,
        listing: Listing,
        cursor: Cursor,
        out: MutableList<ChainArbitragePlan>,
    ) {
        if (cursor.path.size >= ctx.options.maxDepth.coerceAtLeast(1)) return
        val outgoing = ctx.byInput[cursor.item].orEmpty()
        for (step in outgoing) {
            val conv = step.conversion
            if (conv.inputCount <= 0 || conv.outputCount <= 0) continue
            if (conv.output in cursor.visited || cursor.quantity < conv.inputCount) continue
            val batches = cursor.quantity / conv.inputCount
            val produced = batches * conv.outputCount
            val next = Cursor(
                item = conv.output,
                quantity = produced,
                path = cursor.path + step,
                visited = cursor.visited + conv.output,
                processingCost = cursor.processingCost + batches * (conv.processingCost + step.fuelCostPerBatch),
                processingTicks = cursor.processingTicks + batches * step.ticksPerBatch,
            )
            evaluateExits(ctx, listing, next)?.let(out::add)
            search(ctx, listing, next, out)
        }
    }

    private fun evaluateExits(
        ctx: SearchContext,
        listing: Listing,
        cursor: Cursor,
    ): ChainArbitragePlan? {
        val consumed = consumedInputFor(listing.stack.item, cursor.path, cursor.quantity)
        val leftover = (listing.stack.count - consumed).coerceAtLeast(0)
        val leftoverRevenue = leftover * Trading.directUnitPrice(ctx.economy, listing.stack.item)
        val exits = listOfNotNull(
            orderExit(ctx.economy, cursor.item, cursor.quantity),
            directExit(ctx.economy, cursor.item, cursor.quantity),
            if (ctx.options.allowAuctionExit) auctionExit(ctx, cursor.item, cursor.quantity) else null,
        )
        return exits
            .mapNotNull { exit -> buildPlan(ctx.options, listing, cursor, leftoverRevenue, exit) }
            .maxWithOrNull(
                compareBy<ChainArbitragePlan> { it.economics.profitPerMinute }
                    .thenBy { it.economics.expectedNetProfit },
            )
    }

    private fun buildPlan(
        options: ArbitrageOptions,
        listing: Listing,
        cursor: Cursor,
        leftoverRevenue: Double,
        exit: ExitCandidate,
    ): ChainArbitragePlan? {
        val gross = exit.grossRevenue + leftoverRevenue
        val costs = ArbitrageCosts(listing.price, cursor.processingCost, exit.auctionFee)
        val net = gross - costs.totalCost
        val capital = costs.purchaseCost + costs.processingCost
        val margin = if (capital > 0.0) net / capital else 0.0
        if (net < options.minProfit || margin < options.minMargin) return null
        val totalTicks = (BUY_OVERHEAD_TICKS + cursor.processingTicks + exit.sellTicks).coerceAtLeast(1)
        val perMin = net / (totalTicks / TICKS_PER_MINUTE)
        return ChainArbitragePlan(
            listing = listing,
            steps = cursor.path,
            output = cursor.item,
            outputQuantity = cursor.quantity,
            economics = ArbitrageEconomics(costs, gross, net, totalTicks, perMin, exit.channel),
            exitOrder = exit.order,
            exitAuctionPrice = exit.auctionPrice,
        )
    }

    private fun directExit(economy: Economy, output: Item, produced: Int): ExitCandidate? {
        val unit = Trading.directUnitPrice(economy, output)
        if (unit <= 0.0) return null
        return ExitCandidate(produced * unit, 0.0, DIRECT_SELL_TICKS, SaleChannel.DIRECT_SELL, null, null)
    }

    private fun orderExit(economy: Economy, output: Item, produced: Int): ExitCandidate? {
        val order = Trading.bestOrderFor(economy, output, produced) ?: return null
        val filled = minOf(produced, order.remaining)
        if (filled <= 0) return null
        val directUnit = Trading.directUnitPrice(economy, output)
        val gross = filled * order.unitPrice + (produced - filled) * directUnit
        return ExitCandidate(gross, 0.0, ORDER_SELL_TICKS, SaleChannel.BUY_ORDER, order, null)
    }

    private fun auctionExit(ctx: SearchContext, output: Item, produced: Int): ExitCandidate? {
        val competing = ctx.economy.listings
            .asSequence()
            .filter {
                it.source == ListingSource.AUCTION && !it.secondaryCurrency &&
                    !it.stack.isEmpty && it.stack.item == output && it.price > 0.0 &&
                    (ctx.ownerName.isEmpty() || !it.seller.equals(ctx.ownerName, ignoreCase = true))
            }
            .minOfOrNull { it.price / it.stack.count }
        val fair = ctx.fairValue?.estimate(output)?.takeIf { it.isConfident }?.fairValue
        val benchmarkUnit = when {
            competing != null && fair != null -> minOf(competing, fair)
            fair != null -> fair
            else -> competing
        } ?: return null
        val undercut = ctx.options.auctionUndercutRatio.coerceIn(0.0, 0.5)
        val tax = ctx.options.auctionTaxRate.coerceIn(0.0, 0.9)
        val listPrice = floor(benchmarkUnit * produced * (1.0 - undercut)).coerceAtLeast(1.0)
        val fee = listPrice * tax
        return ExitCandidate(listPrice, fee, AUCTION_LIST_TICKS, SaleChannel.AUCTION_HOUSE, null, listPrice)
    }

    private fun consumedInputFor(rootItem: Item, path: List<ConversionStep>, finalOutput: Int): Int {
        var qty = finalOutput
        for (i in path.indices.reversed()) {
            val conv = path[i].conversion
            val batches = qty / conv.outputCount.coerceAtLeast(1)
            qty = batches * conv.inputCount
        }
        return if (path.first().conversion.input == rootItem) qty else finalOutput
    }

    private data class ExitCandidate(
        val grossRevenue: Double,
        val auctionFee: Double,
        val sellTicks: Int,
        val channel: SaleChannel,
        val order: BuyOrder?,
        val auctionPrice: Double?,
    )

    private class SearchContext(
        val economy: Economy,
        val options: ArbitrageOptions,
        val byInput: Map<Item, List<ConversionStep>>,
        val fairValue: FairValueTracker?,
        val ownerName: String,
    )

    private data class Cursor(
        val item: Item,
        val quantity: Int,
        val path: List<ConversionStep>,
        val visited: Set<Item>,
        val processingCost: Double,
        val processingTicks: Int,
    )
}
