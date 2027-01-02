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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Block as McBlock
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent claude-opus-5-6
 */
internal val HOME = BlockPos(300, 10, 300)

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.livingAt(home: BlockPos): MockSmpServer = apply {
    serverHome = home
    mcPlayer.snapTo(home.x + 0.5, home.y.toDouble(), home.z + 0.5, 0f, 0f)
}

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.place(block: McBlock, vararg positions: BlockPos) {
    positions.forEach { world.set(it.x, it.y, it.z, block.defaultBlockState()) }
}

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.placeChest(pos: BlockPos, vararg content: McItemStack) {
    place(McBlocks.CHEST, pos)
    chests[pos] = Array(27) { content.getOrElse(it) { McItemStack.EMPTY } }
}

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.storedIn(chest: BlockPos): Int = chests[chest]?.sumOf { it.count } ?: 0

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.carried(item: Item): Int = agent.body.player.inventory.countItem(item)

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.isAt(pos: BlockPos, distance: Double): Boolean =
    pos.closerToCenterThan(agent.body.player.position(), distance)

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.holdsTotem(): Boolean =
    mcPlayer.inventory.getItem(Inventory.SLOT_OFFHAND).item.toAgent() == Items.TOTEM_OF_UNDYING

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.spawnOpponent(name: String, pos: Vec3, weapon: Item? = null): McPlayer {
    opponents += name
    val opponent = level.playerNamed(name, pos)
    if (weapon != null) opponent.inventory.setItem(0, mcStack(weapon))
    return opponent
}

/**
 * @agent claude-opus-5-6
 */
internal fun mcStack(item: Item, count: Int = 1): McItemStack = McItemStack(item.toMinecraft(), count)

/**
 * @agent claude-opus-5-6
 */
internal fun auction(id: String, item: Item, count: Int, price: Double, seller: String = ""): Listing =
    Listing(id, TestInventories.stack(item, count), price, ListingSource.AUCTION, seller = seller)

/**
 * @agent claude-opus-5-6
 */
internal fun shopOffer(id: String, item: Item, count: Int, price: Double, category: String? = null): Listing =
    Listing(id, TestInventories.stack(item, count), price, ListingSource.SHOP, category)

/**
 * @agent claude-opus-5-6
 */
internal fun quickEconomy(pageDelayTicks: Int = 1, scanIntervalTicks: Int = 0): EconomyOptions = EconomyOptions(
    sellMenu = MenuSpec(confirm = null, pageDelayTicks = pageDelayTicks),
    shopMenu = MenuSpec(pageDelayTicks = pageDelayTicks),
    orderMenu = MenuSpec(pageDelayTicks = pageDelayTicks),
    scanIntervalTicks = scanIntervalTicks,
)

/**
 * @agent claude-opus-5-6
 */
internal val Smp.auctions: AuctionBook get() = checkNotNull(session).auctions

/**
 * A server with an order for 192 blocks, a bot with room for one stack at a time and the chest it takes them from.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun largeOrderScene(): Triple<MockSmpServer, Smp, BlockPos> {
    val server = MockSmpServer(startingBalance = 1000.0).livingAt(HOME)
    val chest = BlockPos(301, 10, 300)
    server.placeChest(chest, *Array(3) { mcStack(Items.DRIED_KELP_BLOCK, 64) })
    for (slot in 1 until Inventory.INVENTORY_SIZE) server.mcPlayer.inventory.setItem(slot, mcStack(Items.STICK))
    server.sellQuotes += SellQuote(Items.DRIED_KELP_BLOCK, 100.0, "blocks")
    server.multipliers["blocks"] = 1.0
    server.buyOrders += BuyOrder("bulk", Items.DRIED_KELP_BLOCK, unitPrice = 240.0, remaining = 192)
    val smp = smpOf(
        senses = server.senses,
        options = Options(
            economy = quickEconomy(),
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        ),
        stash = StashState(home = HOME, chest = chest),
    )
    return Triple(server, smp, chest)
}
