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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.games.smp.FarmOptions
import net.ccbluex.agent.skills.games.smp.Options
import net.ccbluex.agent.skills.market.Arbitrage
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.MenuScanner
import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.skills.market.depositToMenu
import net.ccbluex.agent.skills.market.withdrawFromMenu
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.setBlock
import net.minecraft.core.BlockPos
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.ccbluex.agent.world.item.Items as AgentItems

private val MARKET = BlockPos(2, -60, 0)
private val DELIVERY = BlockPos(-2, -60, 0)

/**
 * Chests stand in for the menus of a market, as their slots and tooltips look the same.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val smpMarket: GameTestScope.() -> Unit = smpScenarios(
    GameTestScope::scansAndMovesItemsInAMenu,
    GameTestScope::fillsALargeOrderInThreeTrips,
    GameTestScope::buysTheSnipeAndNotTheBait,
    GameTestScope::turnsBoughtKelpIntoBlocks,
)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.scansAndMovesItemsInAMenu(agent: TestAgent) {
    clearArena()
    placeChest(MARKET)
    fillContainer(
        MARKET,
        tooltipStack(
            Items.DRIED_KELP_BLOCK,
            16,
            "§x§5§5§F§F§5§5Dried Kelp Bundle",
            "§aPrice: §f$1.2K",
            "§7Seller: §eMerchantOne",
        ),
        tooltipStack(
            Items.BAMBOO_BLOCK,
            1,
            "§bBamboo Buy Order",
            "§aEach: §f$260",
            "§7Delivered: §e32/96",
            "§7Buyer: §fBuilderX",
        ),
        tooltipStack(Items.SUGAR_CANE, 1, "§aSugar Cane", "§eSell: §f$25 each", "§bMultiplier: §a2.4x"),
        tooltipStack(Items.ARROW, 1, "§eNext Page"),
    )
    give("minecraft:bamboo", 16)
    ticks(4)

    agent.run(context, 600, "Did not scan the market and move its items") {
        checkMarketMenu(openChest(MARKET))
        moves(16) { withdrawFromMenu({}, 16) { it.item.item == AgentItems.DRIED_KELP_BLOCK } }
        waitTicks(2)
        openChest(MARKET)
        moves(16) { depositToMenu({}, 16) { it.item.item == AgentItems.BAMBOO } }
    }
    val kelp = carried(Items.DRIED_KELP_BLOCK)
    check(kelp == 16) { "Carries $kelp kelp blocks, not 16" }
    awaitServer("items block 2 -60 0 container.* minecraft:bamboo")
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun checkMarketMenu(menu: ContainerMenu) {
    val scanner = MenuScanner()
    val listings = scanner.listings(menu, ListingSource.AUCTION)
    val kelp = listings.firstOrNull { it.stack.item == AgentItems.DRIED_KELP_BLOCK }
    checkNotNull(kelp) { "Did not find the kelp for sale: $listings" }
    check(kelp.price == 1_200.0 && kelp.seller == "MerchantOne") { "Read a wrong price or seller: $kelp" }

    val orders = scanner.buyOrders(menu)
    check(orders.any { it.unitPrice == 260.0 && it.remaining == 64 && it.buyer == "BuilderX" }) {
        "Did not read the buy order: $orders"
    }
    val quotes = scanner.sellQuotes(menu, "crops")
    check(quotes.any { it.item == AgentItems.SUGAR_CANE && it.unitPrice == 25.0 }) {
        "Did not read the shop's price: $quotes"
    }
    val cane = menu.slots.first { !it.isPlayerInventory && it.item.item == AgentItems.SUGAR_CANE }
    val multiplier = PriceParser.DEFAULT.parseTooltip(cane.item).multiplier
    check(multiplier == 2.4) { "Read a multiplier of $multiplier, not 2.4" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.fillsALargeOrderInThreeTrips(agent: TestAgent) {
    clearArena()
    placeChest(MARKET)
    placeChest(DELIVERY)
    fillContainer(MARKET, *Array(3) { ItemStack(Items.BAMBOO_BLOCK, 64) })
    equip {
        for (slot in 1 until 36) inventory.setItem(slot, ItemStack(Items.STICK))
    }

    val order = BuyOrder("bamboo-192", AgentItems.BAMBOO_BLOCK, unitPrice = 240.0, remaining = 192)
    val book = AuctionBook()
    val trips = agent.run(context, 1200, "Did not deliver 192 blocks") {
        var trips = 0
        while (book.remaining(order) > 0 && trips < 5) {
            val batch = minOf(64, book.remaining(order))
            openChest(MARKET)
            moves(batch) { withdrawFromMenu({}, batch) { it.item.item == order.item } }
            waitTicks(2)
            openChest(DELIVERY)
            moves(batch) { depositToMenu({}, batch) { it.item.item == order.item } }
            book.delivered(order, batch)
            trips++
            waitTicks(2)
        }
        trips
    }
    check(trips == 3) { "Went $trips times, not 3" }
    check(book.remaining(order) == 0) { "${book.remaining(order)} blocks are missing" }
    check(carried(Items.BAMBOO_BLOCK) == 0) { "Still carries ordered blocks" }
    val delivered = countIn(DELIVERY, Items.BAMBOO_BLOCK)
    check(delivered == 192) { "Delivered $delivered blocks, not 192" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.buysTheSnipeAndNotTheBait(agent: TestAgent) {
    clearArena()
    placeChest(MARKET)
    fillContainer(
        MARKET,
        auction(ItemStack(Items.DIAMOND), "$4,500", "ScammerA"),
        auction(ItemStack(Items.DIAMOND), "$950", "ScammerA"),
        auction(ItemStack(Items.DIAMOND), "$400", "TraderA"),
        auction(ItemStack(Items.DIAMOND), "$410", "TraderB"),
        auction(ItemStack(Items.DIAMOND), "$390", "TraderC"),
        auction(ItemStack(Items.DIAMOND, 4), "$600", "Mispricer"),
        auction(ItemStack(Items.EMERALD), "$8,000", "WashBot"),
        auction(ItemStack(Items.EMERALD), "$2,200", "WashBot"),
    )

    agent.run(context, 600, "Did not buy the cheap diamonds") {
        val menu = openChest(MARKET)
        val slot = slotOfSnipe(menu)
        check(slot == 5) { "Chose slot $slot, not the cheap diamonds in 5" }
        body.clickContainer(slot, 0, ContainerInput.QUICK_MOVE)
        waitTicks(2)
        body.closeContainer()
        waitTicks(4)
    }
    check(carried(Items.DIAMOND) == 4) { "Carries ${carried(Items.DIAMOND)} diamonds, not 4" }
    check(carried(Items.EMERALD) == 0) { "Bought the emeralds of a single seller" }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun slotOfSnipe(menu: ContainerMenu): Int {
    val scanned = MenuScanner().listings(menu, ListingSource.AUCTION)
    val tracker = FairValueTracker(FairValueOptions(minSamples = 3, minDistinctSellers = 3, minSnipeMargin = 0.20))
    val snipes = tracker.snipes(market(10_000.0, scanned), EconomyOptions(reserveBalance = 500.0))
    val diamond = checkNotNull(tracker.estimate(AgentItems.DIAMOND)) { "Knows no value of diamonds" }
    check(diamond.isConfident && diamond.fairValue in 380.0..420.0) { "The bait moved the fair value: $diamond" }
    check(tracker.isOverpriced(scanned.first { it.price == 4_500.0 })) { "Took the bait for a fair price" }
    val emerald = checkNotNull(tracker.estimate(AgentItems.EMERALD)) { "Knows no value of emeralds" }
    check(!emerald.isConfident) { "Trusts the prices of a single seller: $emerald" }

    val target = snipes.single().listing
    check(target.price == 600.0) { "Wants $target, not the diamonds for 600" }
    val button = MenuButton.ByListing(
        item = ItemMatch.of(target.stack.item),
        maxPrice = target.price,
        seller = target.seller,
        minCount = target.stack.count,
    )
    return menu.slots.single(button::matches).index
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun GameTestScope.turnsBoughtKelpIntoBlocks(agent: TestAgent) {
    clearArena()
    placeChest(MARKET)
    setBlock(BlockPos(-2, -60, 0), "minecraft:smoker")
    setBlock(BlockPos(-2, -60, 2), "minecraft:crafting_table")
    awaitServer("block -2 -60 2 minecraft:crafting_table")
    fillContainer(
        MARKET,
        auction(ItemStack(Items.SUGAR_CANE, 16), "$160", "CaneTrader"),
        auction(ItemStack(Items.KELP, 9), "$45", "KelpTrader"),
    )
    give("minecraft:coal", 4)
    ticks(4)

    val economy = agent.run(context, 600, "Did not buy the kelp") {
        val economy = market(
            2_000.0,
            MenuScanner().listings(openChest(MARKET), ListingSource.AUCTION),
            BuyOrder("cane", AgentItems.SUGAR_CANE, unitPrice = 15.0, remaining = 16),
            BuyOrder("kelp", AgentItems.DRIED_KELP_BLOCK, unitPrice = 2_200.0, remaining = 4),
        )
        val deal = Arbitrage.find(economy, EconomyOptions(reserveBalance = 200.0)).first()
        check(deal.plan.output == AgentItems.DRIED_KELP_BLOCK && deal.plan.steps.isNotEmpty()) {
            "Chose $deal, not to dry and pack the kelp"
        }
        moves(9) { withdrawFromMenu({}, 9) { it.item.item == AgentItems.KELP } }
        economy
    }
    val options = Options(farm = FarmOptions(dryBatchSize = 9))
    playSmp(agent, smpConfig("DryingKelp", options = options).withEconomy(economy), 1600, "Did not dry the kelp") {
        it.done("DryingKelp") > 0
    }
    val dried = carried(Items.DRIED_KELP)
    check(dried == 9) { "Carries $dried dried kelp, not 9" }
    val crafted = agent.run(context, 400, "Did not craft the block") {
        craft(GridRecipes.of(AgentItems.DRIED_KELP_BLOCK).first()).also { waitTicks(4) }
    }
    check(crafted == 1) { "Crafted $crafted blocks, not 1" }
    check(carried(Items.DRIED_KELP_BLOCK) == 1) { "Carries no kelp block" }
}

/**
 * @agent claude-opus-5-6
 */
private fun GameTestScope.placeChest(pos: BlockPos) {
    setBlock(pos, "minecraft:chest")
    awaitServer("block ${pos.x} ${pos.y} ${pos.z} minecraft:chest")
}

/**
 * @agent claude-opus-5-6
 */
private fun auction(stack: ItemStack, price: String, seller: String): ItemStack =
    tooltipStack(stack.item, stack.count, "§bOffer of $seller", "§aPrice: §f$price", "§7Seller: §e$seller")

/**
 * @agent claude-opus-5-6
 */
private fun market(money: Double, offers: List<Listing>, vararg orders: BuyOrder): Economy = object : Economy {
    override val balance: Double = money
    override val listings: List<Listing> = offers
    override val buyOrders: List<BuyOrder> = orders.toList()
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun Agent.openChest(pos: BlockPos): ContainerMenu {
    check(useBlock(pos.toAgent()) { body.containerMenu != null }) { "Could not open the chest at $pos" }
    waitTicks(4)
    return checkNotNull(body.containerMenu) { "The chest at $pos closed again" }
}

/**
 * @agent claude-opus-5-6
 */
private inline fun moves(count: Int, move: () -> MenuOutcome) {
    val outcome = move()
    check(outcome is MenuOutcome.Succeeded && outcome.itemsMoved == count) { "Did not move $count items: $outcome" }
}
