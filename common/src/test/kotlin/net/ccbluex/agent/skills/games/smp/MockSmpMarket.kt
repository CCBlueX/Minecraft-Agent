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

import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.item.Item
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * The bot's own auctions and posted orders, which buyers and sellers take after a while.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpMarket(private val server: MockSmpServer) {

    data class OwnAuction(
        val id: String,
        val item: Item,
        val quantity: Int,
        val price: Double,
        val listedAtTick: Int,
        var expired: Boolean = false,
    )

    data class PostedOrder(val item: Item, val quantity: Int, val unitPrice: Double, val postedAtTick: Int)

    val racedListingIds = HashSet<String>()
    var instantAuctionSell: Boolean = true
    var ownAuctionBuyDelayTicks: Int = 8
    val ownAuctionItemDelays = HashMap<Item, Int>()
    val ownAuctions = ArrayList<OwnAuction>()

    var autoFillPostedOrders: Boolean = false
    var postedOrderFillDelayTicks: Int = 6
    val postedOrdersLog = ArrayList<String>()
    val postedOrders = ArrayList<PostedOrder>()
    val claimableStacks = ArrayList<McItemStack>()

    var maxLockedCapital: Double = 0.0
    var peakEquity: Double = 0.0
    private var nextOwnId = 1

    fun tick() {
        ownAuctions.filter(::isBought).forEach { own ->
            removeAuction(own)
            settleAuction(own.item, own.price)
        }
        val locked = ownAuctions.sumOf { it.price } + postedOrders.sumOf { it.quantity * it.unitPrice }
        maxLockedCapital = maxOf(maxLockedCapital, locked)
        peakEquity = maxOf(peakEquity, server.balance + locked)
        fillPostedOrders()
    }

    fun sellHeld(priceText: String) {
        val price = priceText.trim().toDoubleOrNull() ?: return
        val slot = server.mcPlayer.inventory.selectedSlot
        val stack = server.mcPlayer.inventory.getItem(slot)
        if (price <= 0.0 || stack.isEmpty) return
        server.mcPlayer.inventory.setItem(slot, McItemStack.EMPTY)
        val item = stack.item.toAgent()
        if (instantAuctionSell) return settleAuction(item, price)
        val own = OwnAuction("own-${nextOwnId++}", item, stack.count, price, server.ticksElapsed)
        ownAuctions += own
        server.listings += Listing(own.id, stack.toAgent(), price, ListingSource.AUCTION, seller = server.playerName)
    }

    fun reclaim(clicked: McItemStack) {
        val own = ownAuctions.firstOrNull { it.item == clicked.item.toAgent() } ?: return
        removeAuction(own)
        server.giveItem(own.item, own.quantity)
        server.currentMenu = null
    }

    fun claim(stack: McItemStack) {
        val index = claimableStacks.indexOfFirst { it.item == stack.item && it.count == stack.count }
        if (index >= 0) claimableStacks.removeAt(index)
    }

    fun recordPostedOrder(arguments: String) {
        postedOrdersLog += arguments.trim()
        val parts = arguments.trim().split(Regex("""\s+"""))
        val quantity = parts.getOrNull(1)?.toIntOrNull() ?: return
        val unitPrice = parts.getOrNull(2)?.toDoubleOrNull() ?: return
        val escrow = quantity * unitPrice
        if (!autoFillPostedOrders || quantity <= 0 || unitPrice <= 0.0 || server.balance < escrow) return
        server.balance -= escrow
        server.flipSpent += escrow
        postedOrders += PostedOrder(Item.of(parts.first()), quantity, unitPrice, server.ticksElapsed)
    }

    private fun isBought(own: OwnAuction): Boolean {
        val delay = ownAuctionItemDelays[own.item] ?: ownAuctionBuyDelayTicks
        if (own.expired || server.ticksElapsed - own.listedAtTick < delay) return false
        val unitPrice = own.price / own.quantity
        return server.listings.none {
            it.source == ListingSource.AUCTION && it.stack.item == own.item &&
                !it.seller.equals(server.playerName, ignoreCase = true) && it.price / it.stack.count <= unitPrice
        }
    }

    private fun removeAuction(own: OwnAuction) {
        ownAuctions.remove(own)
        server.listings.removeAll { it.id == own.id }
    }

    private fun settleAuction(item: Item, price: Double) {
        val net = price * (1.0 - server.auctionTaxRate)
        server.earn(net)
        server.auctionRevenue += net
        server.auctionSalesLog += item to price
        server.chat.emitMessage("§aBuyer bought your auction for $${"%.2f".format(net)}!")
    }

    private fun fillPostedOrders() {
        if (!autoFillPostedOrders) return
        val filled = postedOrders.filter { server.ticksElapsed - it.postedAtTick >= postedOrderFillDelayTicks }
        postedOrders.removeAll(filled)
        for (order in filled) {
            claimableStacks += McItemStack(order.item.toMinecraft(), order.quantity)
            val name = order.item.id.substringAfter(':')
            server.chat.emitMessage("§aYour buy order for ${order.quantity} $name was filled! Claim your items.")
        }
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun traderOptions(
    exposure: ExposureLimits = ExposureLimits(),
    reserve: Double = 200.0,
    maxPosted: Int = 2,
    minStash: Int = 4,
): Options = Options(
    economy = EconomyOptions(
        reserveBalance = reserve,
        minProfit = 25.0,
        shopMenu = MenuSpec(pageDelayTicks = 1),
        orderMenu = MenuSpec(pageDelayTicks = 1),
        sellMenu = MenuSpec(confirm = null, pageDelayTicks = 1),
        scanIntervalTicks = 0,
        auctionCooldownTicks = 4,
        maxPostedOrders = maxPosted,
        exposure = exposure,
    ),
    stash = StashOptions(minStashItems = minStash),
    farm = FarmOptions(dryKelp = false),
)
