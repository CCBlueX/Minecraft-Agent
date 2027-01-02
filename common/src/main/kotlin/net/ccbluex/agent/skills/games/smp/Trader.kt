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
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.burnTicks
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.market.Arbitrage
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.ChainPlan
import net.ccbluex.agent.skills.market.ConversionStep
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.OwnOrder
import net.ccbluex.agent.skills.market.ProcessingKind
import net.ccbluex.agent.skills.market.ProfitChains
import net.ccbluex.agent.skills.market.Repricing
import net.ccbluex.agent.skills.market.Sale
import net.ccbluex.agent.skills.market.SaleChannel
import net.ccbluex.agent.skills.market.Snipe
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * What the bot harvests and processes to sell it.
 *
 * @agent gemini-4-neon
 */
internal val GOODS: Set<Item> = setOf(
    Items.BAMBOO, Items.BAMBOO_BLOCK, Items.KELP, Items.DRIED_KELP, Items.DRIED_KELP_BLOCK,
    Items.SUGAR_CANE, Items.PAPER, Items.CACTUS, Items.WHEAT, Items.HAY_BLOCK, Items.BREAD,
    Items.MELON_SLICE, Items.PUMPKIN, Items.NETHER_WART, Items.CARROT, Items.POTATO, Items.BEETROOT,
    Items.COBBLESTONE, Items.RAW_IRON, Items.IRON_INGOT, Item.of("iron_block"),
    Items.GOLD_INGOT, Item.of("quartz"), Item.of("gold_nugget"), Items.BLAZE_ROD,
    Items.CHORUS_FRUIT, Item.of("chorus_flower"),
) + GRINDER_DROPS

private val ORDERED_INPUTS = listOf(Items.KELP, Items.SUGAR_CANE, Items.BAMBOO, Items.RAW_IRON, Items.WHEAT)

/**
 * Decides what the bot buys and sells.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Trader(private val session: Session) {
    private val agent = session.agent
    private val options = session.options.economy
    private val ledger = session.config.ledger
    private val costs = HashMap<Item, Double>()
    private var furnacesCheckedAt = -FURNACE_CHECK_TICKS
    private var hasFurnace = false
    val market = MarketCache(session)
    val fairValue get() = market.fairValue
    val book = AuctionBook(options, session.name)
    var filledOrders = 0

    init {
        ledger?.register(session.name)
    }

    private val inventory get() = agent.body.player.inventory
    private val commands get() = session.senses.commands

    val canAuction: Boolean get() = commands.sellAuction(1L) != null && book.hasFreeSlot

    fun onEvent(event: ServerEvent) {
        market.onEvent(event)
        when (event) {
            is ServerEvent.AuctionSold ->
                book.sold(event.amount)?.let { fairValue.recordSale(it.item, session.marketTicks) }
            is ServerEvent.PostedOrderFilled -> filledOrders++
            is ServerEvent.AuctionExpired -> book.expireOldest()
            else -> Unit
        }
    }

    fun report() {
        ledger?.report(session.name, session.economy?.balance ?: 0.0, committed())
    }

    private fun committed(): Map<Item, Double> =
        (book.committed.entries + costs.entries).groupingBy { it.key }.fold(0.0) { sum, entry -> sum + entry.value }

    private fun canAfford(item: Item, price: Double): Boolean = ledger == null ||
        price <= options.exposure.budgetFor(item, ledger.cash, 0.0, ledger.committed(session.marketTicks))

    fun unitPrice(item: Item): Double {
        val economy = session.economy ?: return 0.0
        return maxOf(Trading.directUnitPrice(economy, item), Trading.bestOrderFor(economy, item, 64)?.unitPrice ?: 0.0)
    }

    fun carriedGoods(): Map<Item, Int> = inventory.stacks
        .filter { it.item in GOODS && !session.isValuable(it) }
        .groupingBy { it.item }
        .fold(0) { sum, stack -> sum + stack.count }

    fun carriedGoodsValue(): Double = carriedGoods().entries.sumOf { (item, count) -> unitPrice(item) * count }

    fun isForSale(stack: ItemStack): Boolean = stack.item in costs

    fun boughtToSell(item: Item, price: Double) {
        costs.merge(item, price, Double::plus)
        report()
    }

    fun forgetCost(item: Item) {
        if (inventory.countItem(item) == 0) costs.remove(item)
        report()
    }

    fun bestSnipe(): Snipe? {
        val economy = session.economy ?: return null
        if (commands.market.auction == null || !canAuction && commands.sellAuction(1L) != null) return null
        return fairValue.snipes(economy, options, session.name, allCommitted(), session.marketTicks)
            .firstOrNull { canAfford(it.listing.stack.item, it.listing.price) }
    }

    fun bestDeal(): Arbitrage? {
        val economy = session.economy ?: return null
        if (commands.market.auction == null && commands.market.shop == null) return null
        return Arbitrage
            .find(economy, options, doable(economy), fairValue, session.name, allCommitted(), canAuction)
            .firstOrNull { hasCommandFor(it.plan.sale) && canAfford(it.listing.stack.item, it.listing.price) }
    }

    private fun allCommitted() = ledger?.committed(session.marketTicks) ?: committed()

    private fun hasCommandFor(sale: Sale): Boolean = when (sale.channel) {
        SaleChannel.BUY_ORDER -> commands.market.orders != null
        SaleChannel.DIRECT_SELL -> commands.market.sell != null
        SaleChannel.AUCTION_HOUSE -> canAuction
    }

    /**
     * The carried goods that bring most when sold at once. With the auction slots full, what would sell better there
     * stays as long as there is room for it.
     */
    fun bestSale(): ChainPlan? {
        val economy = session.economy ?: return null
        if (commands.market.sell == null && commands.market.orders == null) return null
        val waitsForSlot = !book.hasFreeSlot && commands.sellAuction(1L) != null && inventory.freeSlots > 2
        val steps = doable(economy)
        return carriedGoods()
            .filter { (item, count) ->
                !waitsForSlot || Trading.auctionSale(economy, item, minOf(count, 64), options) == null
            }
            .mapNotNull { (item, count) -> ProfitChains.bestChain(economy, item, count, steps) }
            .maxByOrNull { it.netProfit }
    }

    fun bestAuction(): Pair<Int, Sale>? {
        val economy = session.economy ?: return null
        if (!canAuction) return null
        val stashable = session.stashableSlots()
        return inventory.stacks.withIndex()
            .filter { (slot, stack) -> stack.item in GOODS || isForSale(stack) || slot in stashable }
            .mapNotNull { (slot, stack) ->
                Trading.auctionSale(economy, stack.item, stack.count, options)?.let { slot to it }
            }
            .maxByOrNull { (_, sale) -> sale.revenue }
    }

    fun nextRepricing(): Repricing? {
        val economy = session.economy ?: return null
        if (commands.market.auctionManage == null && commands.market.auction == null) return null
        return book.repricings(economy, session.ticks).firstOrNull()
    }

    /**
     * The best order for more of an item than the bot carries.
     */
    fun orderToSupply(): BuyOrder? {
        val economy = session.economy ?: return null
        if (commands.market.orders == null) return null
        return economy.buyOrders
            .filter { book.remaining(it) > 0 && it.unitPrice > Trading.directUnitPrice(economy, it.item) }
            .maxWithOrNull(compareBy({ it.unitPrice }, { book.remaining(it) }))
            ?.takeIf { inventory.countItem(it.item) < book.remaining(it) }
    }

    fun orderToPost(): OwnOrder? {
        val economy = session.economy ?: return null
        if (commands.market.postOrder == null) return null
        return book.proposeOrder(economy, ORDERED_INPUTS, fairValue, doable(economy))
            ?.takeIf { canAfford(it.input, it.quantity * it.unitPrice) }
    }

    fun doable(economy: Economy): List<ConversionStep> = ProfitChains.catalogFor(economy).filter {
        when (it.kind) {
            ProcessingKind.CRAFT -> GridRecipes.of(it.conversion.output).isNotEmpty()
            ProcessingKind.SMOKE, ProcessingKind.SMELT -> hasFuel() && hasFurnaceNear()
        }
    }

    private fun hasFuel(): Boolean = SMELT_FUELS.any { burnTicks(it) > 0 && inventory.countItem(it) > 0 }

    private fun hasFurnaceNear(): Boolean {
        if (inventory.countItem(Items.SMOKER) > 0 || inventory.countItem(Items.FURNACE) > 0) return true
        if (session.ticks - furnacesCheckedAt >= FURNACE_CHECK_TICKS) {
            furnacesCheckedAt = session.ticks
            hasFurnace = agent.body.level
                .nearestBlocks(agent.body.player.blockPosition(), FURNACE_RANGE, 3, 1) { _, state ->
                    state.`is`(Blocks.SMOKER) || state.`is`(Blocks.FURNACE)
                }
                .isNotEmpty()
        }
        return hasFurnace
    }

    private companion object {
        const val FURNACE_CHECK_TICKS = 20L
        const val FURNACE_RANGE = 12
    }
}
