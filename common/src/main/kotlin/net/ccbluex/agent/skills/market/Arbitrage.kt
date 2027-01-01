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

/**
 * Buying [listing] to sell it for more, as it is when [plan] has no steps.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class Arbitrage(
    public val listing: Listing,
    public val plan: ChainPlan,
    public val netProfit: Double,
    public val profitPerMinute: Double,
) {
    public companion object {
        private const val BUY_TICKS = 25

        /**
         * Every deal that earns enough, the most profitable per minute first.
         */
        @JvmStatic
        @JvmOverloads
        public fun find(
            economy: Economy,
            options: EconomyOptions = EconomyOptions(),
            steps: List<ConversionStep> = ProfitChains.catalogFor(economy),
            fairValue: FairValueTracker? = null,
            owner: String = "",
            committed: Map<Item, Double> = emptyMap(),
            canAuction: Boolean = true,
        ): List<Arbitrage> {
            val market = ArbitrageMarket(economy, options, fairValue, owner, committed, canAuction)
            return economy.listings
                .filter { it.isBuyable && it.price <= options.spendable(economy) && !it.isBy(owner) }
                .mapNotNull { listing ->
                    ProfitChains.plans(listing.stack.item, listing.stack.count, steps, market::sales)
                        .mapNotNull { market.deal(listing, it) }
                        .maxWithOrNull(BEST)
                }
                .sortedWith(BEST.reversed())
        }

        private val BEST = compareBy<Arbitrage>({ it.profitPerMinute }, { it.netProfit })

        private class ArbitrageMarket(
            private val economy: Economy,
            private val options: EconomyOptions,
            private val fairValue: FairValueTracker?,
            private val owner: String,
            private val committed: Map<Item, Double>,
            private val canAuction: Boolean,
        ) {
            fun sales(output: Item, produced: Int): List<Sale> {
                val direct = Trading.directUnitPrice(economy, output) * produced
                return listOfNotNull(
                    Trading.instantSale(economy, output, produced).takeIf { it.revenue > 0.0 },
                    Sale(SaleChannel.DIRECT_SELL, direct).takeIf { direct > 0.0 },
                    if (canAuction) auction(output, produced) else null,
                )
            }

            private fun auction(output: Item, produced: Int): Sale? {
                val fair = fairValue?.estimate(output)?.takeIf { it.isConfident }?.fairValue
                val unit = listOfNotNull(economy.cheapestAuction(output, owner)?.unitPrice, fair).minOrNull()
                    ?: return null
                val price = options.undercut(unit * produced)
                val fee = price * options.auctionTaxRate
                return Sale(SaleChannel.AUCTION_HOUSE, price - fee, listPrice = price, fee = fee)
            }

            fun deal(listing: Listing, plan: ChainPlan): Arbitrage? {
                val item = listing.stack.item
                val isFlip = plan.steps.isEmpty()
                if (isFlip && plan.sale.channel != SaleChannel.BUY_ORDER) return null
                if (!isFlip && (listing.price > budget(item) || fairValue?.isOverpriced(listing) == true)) return null
                val isAuction = plan.sale.channel == SaleChannel.AUCTION_HOUSE
                val velocity = if (isAuction) fairValue?.velocity(plan.output) ?: 1.0 else 1.0
                val capital = listing.price + plan.processingCost
                if (isAuction && (velocity < options.exposure.minVelocity || capital > budget(plan.output))) return null

                val left = (listing.stack.count - plan.consumed) * Trading.directUnitPrice(economy, item)
                val profit = plan.netProfit + left - listing.price
                if (profit < options.minProfit || profit < capital * options.minMargin) return null
                val perMinute = profit * TICKS_PER_MINUTE / (BUY_TICKS + plan.ticks)
                return Arbitrage(listing, plan, profit, perMinute * velocity)
            }

            private fun budget(item: Item): Double =
                options.exposure.budgetFor(item, economy.balance, options.reserveBalance, committed)
        }
    }
}
