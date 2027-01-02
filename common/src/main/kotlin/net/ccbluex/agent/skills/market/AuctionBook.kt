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
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.world.item.Item
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A stack the bot put up for auction.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class OwnAuction @JvmOverloads constructor(
    public val id: Int,
    public val item: Item,
    public val quantity: Int,
    public val price: Double,
    public val listedAtTick: Long,
    public val isExpired: Boolean = false,
) {
    public val unitPrice: Double get() = price / quantity
}

/**
 * What to do with an auction nobody buys: list it again for [newPrice], or sell it at once when that is null.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class Repricing(
    public val auction: OwnAuction,
    public val newPrice: Double?,
    public val isExpired: Boolean,
)

/**
 * A buy order of the bot's own, for an [input] it can process with profit.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class OwnOrder(
    public val input: Item,
    public val quantity: Int,
    public val unitPrice: Double,
    public val output: Item,
    public val expectedProfit: Double,
)

/**
 * The bot's own auctions, its own buy orders and what it still owes to the orders of others.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class AuctionBook @JvmOverloads constructor(
    private val options: EconomyOptions = EconomyOptions(),
    public val owner: String = "",
) {
    /**
     * All of a book, as it is saved; [owed] is by the order's id.
     */
    public data class Snapshot @JvmOverloads constructor(
        public val auctions: List<OwnAuction> = emptyList(),
        public val orders: List<OwnOrder> = emptyList(),
        public val owed: Map<String, Int> = emptyMap(),
        public val profit: Double = 0.0,
        public val sales: Int = 0,
        public val nextId: Int = 1,
    )

    private var state = Snapshot()

    public val auctions: List<OwnAuction> get() = state.auctions

    public val orders: List<OwnOrder> get() = state.orders

    public val profit: Double get() = state.profit

    public val sales: Int get() = state.sales

    public val hasFreeSlot: Boolean get() = auctions.size < options.auctionSlots

    public val committed: Map<Item, Double>
        get() = (auctions.map { it.item to it.price } + orders.map { it.input to it.quantity * it.unitPrice })
            .groupingBy { it.first }
            .fold(0.0) { sum, (_, money) -> sum + money }

    public fun list(item: Item, quantity: Int, price: Double, nowTicks: Long): OwnAuction {
        val auction = OwnAuction(state.nextId, item, quantity, price, nowTicks)
        state = state.copy(auctions = auctions + auction, nextId = state.nextId + 1)
        return auction
    }

    /**
     * Removes the auction that best fits a payment of [amount]; null when none is open.
     */
    public fun sold(amount: Double): OwnAuction? {
        val auction = auctions.minByOrNull {
            minOf(abs(it.price * (1.0 - options.auctionTaxRate) - amount), abs(it.price - amount))
        } ?: return null
        state = state.copy(auctions = auctions - auction, profit = profit + amount, sales = sales + 1)
        return auction
    }

    public fun expireOldest() {
        val oldest = auctions.firstOrNull { !it.isExpired } ?: return
        state = state.copy(auctions = auctions.map { if (it == oldest) it.copy(isExpired = true) else it })
    }

    public fun remove(auction: OwnAuction) {
        state = state.copy(auctions = auctions.filter { it.id != auction.id })
    }

    /**
     * The auctions that ran out or that somebody undercut.
     */
    public fun repricings(economy: Economy, nowTicks: Long): List<Repricing> = auctions.mapNotNull { auction ->
        val isExpired = auction.isExpired || nowTicks - auction.listedAtTick >= options.listingTtlTicks
        val rival = economy.cheapestAuction(auction.item, owner)?.unitPrice
        val isUndercut = rival != null && rival < auction.unitPrice - 1.0E-6
        if (!isExpired && !isUndercut) return@mapNotNull null
        val price = options.undercut(minOf(auction.price, (rival ?: auction.unitPrice) * auction.quantity))
        val instant = Trading.instantSale(economy, auction.item, auction.quantity).revenue
        val isWorthIt = price >= options.minAuctionPrice && price * (1.0 - options.auctionTaxRate) > instant
        Repricing(auction, price.takeIf { isWorthIt }, auction.isExpired || isExpired && !isUndercut)
    }

    public fun remaining(order: BuyOrder): Int = minOf(state.owed[order.id] ?: Int.MAX_VALUE, order.remaining)

    public fun delivered(order: BuyOrder, count: Int) {
        state = state.copy(owed = state.owed + (order.id to (remaining(order) - count).coerceAtLeast(0)))
    }

    /**
     * The most profitable order for one of the [inputs] that the bot can afford to post and process with [steps].
     */
    internal fun proposeOrder(
        economy: Economy,
        inputs: Collection<Item>,
        fairValue: FairValueTracker? = null,
        steps: List<ConversionStep> = ProfitChains.catalogFor(economy),
    ): OwnOrder? {
        if (orders.size >= options.maxPostedOrders) return null
        return inputs.filter { input -> orders.none { it.input == input } }
            .mapNotNull { propose(economy, it, steps, fairValue) }
            .maxByOrNull { it.expectedProfit }
    }

    private fun propose(
        economy: Economy,
        input: Item,
        steps: List<ConversionStep>,
        fairValue: FairValueTracker?,
    ): OwnOrder? {
        val chain = ProfitChains.bestChain(economy, input, PROBE, steps)?.takeIf { it.steps.isNotEmpty() }
            ?: return null
        val isSlow = (fairValue?.velocity(chain.output) ?: 1.0) < options.exposure.minVelocity
        if (chain.sale.channel == SaleChannel.AUCTION_HOUSE && isSlow) return null
        val rival = Trading.bestOrderFor(economy, input, PROBE)?.unitPrice ?: 0.0
        val bid = ceil(maxOf(Trading.directUnitPrice(economy, input), rival * 1.05, 1.0))
        val earned = chain.netProfit / chain.consumed - bid
        val budget = options.exposure.budgetFor(input, economy.balance, options.reserveBalance, committed)
        val batch = chain.steps.first().conversion.inputCount
        val quantity = minOf(chain.consumed, (budget / bid).toInt()) / batch * batch
        if (earned <= 0.0 || earned < bid * options.minOrderMargin || quantity <= 0) return null
        return OwnOrder(input, quantity, bid, chain.output, quantity * earned)
    }

    public fun post(order: OwnOrder) {
        state = state.copy(orders = orders + order)
    }

    public fun claim(order: OwnOrder) {
        state = state.copy(orders = orders - order)
    }

    public fun snapshot(): Snapshot = state

    public fun restore(snapshot: Snapshot) {
        state = snapshot
    }

    private companion object {
        const val PROBE = 36
    }
}
