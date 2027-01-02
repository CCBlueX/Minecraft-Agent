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
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.PriceParser
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Simulated chest-GUI menus for [MockSmpServer]: dimension selector, paged shop & auction house with confirm click,
 * paged buy-order book with delivery chest, close-to-sell chest with multipliers, virtual ender chest, physical chests
 * and two-step grave recovery menus.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpMenus(private val server: MockSmpServer) {

    private var kind = ""
    private var page = 1
    private var category: String? = null
    private var selectedListing: Listing? = null
    private var selectedOrder: BuyOrder? = null
    private var gravePos: BlockPos? = null
    private var station: MockStation? = null
    private var slots = emptyContainer()
    private val furnace = MockSmpFurnace(server)
    private val brewing = MockSmpBrewing(server)
    private val crafting = MockSmpCrafting(server)
    private var rtpCount = 0
    internal var listingsPerPage: Int = 2

    fun furnaceState(): MockSmpFurnace = furnace

    fun brewingState(): MockSmpBrewing = brewing

    fun tick() {
        furnace.tick()
        brewing.tick()
    }

    fun stationAt(pos: BlockPos, state: BlockState): MockStation? = when (state.block.id.substringAfter(':')) {
        "crafting_table" -> crafting
        "furnace" -> furnace.at(pos, isFast = false)
        "smoker", "blast_furnace" -> furnace.at(pos, isFast = true)
        "brewing_stand" -> brewing
        "anvil", "chipped_anvil", "damaged_anvil" -> server.stations.anvil
        "smithing_table" -> server.stations.smithingTable
        "enchanting_table" -> server.stations.enchantingTable
        "grindstone" -> server.stations.grindstone
        else -> null
    }

    fun openStation(opened: MockStation) {
        kind = "station"
        station = opened
        server.currentMenu = opened.open()
    }

    fun openShulkerContainer(pos: BlockPos) =
        open("shulker", server.items.shulkerContainers.computeIfAbsent(pos) { emptyContainer() })

    fun openChest(pos: BlockPos) = open("chest", server.chests.computeIfAbsent(pos) { emptyContainer() })

    fun openGraveLoot(pos: BlockPos) {
        gravePos = pos
        open("grave-loot", server.graveLoot[pos] ?: emptyContainer())
    }

    fun openRtpDimensionMenu() = open(
        "rtp",
        containerOf(
            11 to named(Items.OAK_LOG, "§aOverworld"),
            13 to named(Items.END_STONE, "§eEnd"),
            15 to named(Items.OBSIDIAN, "§cNether"),
        ),
    )

    fun openSellMenu() = open("sell", emptyContainer())

    fun openEnderChestMenu() = open("ec", server.enderChest)

    fun openGravesMenu() {
        val grave = named(Items.CHEST, "§6Grave #1")
        open("graves-list", if (server.activeGrave != null) containerOf(13 to grave) else emptyContainer())
    }

    fun openShopMenu() {
        val offers = server.listings.filter { it.source == ListingSource.SHOP }
        val categories = offers.mapNotNull { it.category }.distinct()
        when {
            categories.isNotEmpty() -> open("shop-categories", grid(categories) { named(Items.CHEST, "§e$it") })
            offers.isNotEmpty() -> openListings("shop-items")
            else -> open(
                "shop-items",
                grid(server.sellQuotes.take(14)) {
                    named(it.item, "§e${it.item.id}", lore = listOf("§eSell: §a$${it.unitPrice} each"))
                },
            )
        }
    }

    fun openAuctionMenu() = openListings("ah-items")

    fun openAuctionManageMenu() = open(
        "ah-manage",
        server.market.ownAuctions.take(18).map { own ->
            val status = if (own.expired) "§cExpired - Click to claim" else "§eActive - Click to cancel"
            named(own.item, "§b${own.id}", own.quantity, listOf(status))
        }.toContainer(),
    )

    fun openOrdersMenu() = openOrders()

    fun openOrdersClaimMenu() =
        open("orders-claim", server.market.claimableStacks.take(27).map { it.copy() }.toContainer())

    fun handleClick(slot: Int, button: Int, type: ContainerInput) {
        if (kind == "station") {
            station?.click(slot, button, type)
            return
        }
        val clicked = slots.getOrNull(slot)
        if (kind == "ah-manage") return server.market.reclaim(clicked ?: return)
        if (type == ContainerInput.QUICK_MOVE) return if (clicked != null) take(slot) else put(slot - slots.size)
        if (clicked != null) press(clicked, PriceParser.stripFormatting(clicked.hoverName.string))
    }

    private fun press(clicked: McItemStack, label: String) {
        when (kind) {
            "rtp" -> if (RTP_DIMENSIONS.any { it in label }) teleportRandomly()
            "graves-list" -> if ("Grave" in label) {
                open("graves-confirm", containerOf(13 to named(Items.ENDER_PEARL, "§aTeleport")))
            }
            "graves-confirm" -> if ("Teleport" in label) {
                server.currentMenu = null
                server.activeGrave?.let { server.startWarmup(Vec3.atBottomCenterOf(it.pos)) }
            }
            "shop-categories" -> openListings("shop-items", ofCategory = label)
            "shop-items", "ah-items" -> pressListing(clicked, label)
            "buy-confirm" -> if ("Confirm" in label) finishPurchase()
            "orders-list" -> pressOrder(clicked, label)
            "order-deliver" -> if ("Confirm" in label) finishOrderDelivery()
        }
    }

    fun handleClose() {
        when (kind) {
            "station" -> station?.close()
            "sell" -> settleSellMenu()
            "grave-loot" -> gravePos?.takeIf { slots.all { stack -> stack.isEmpty } }?.let { pos ->
                server.world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
                server.graveLoot.remove(pos)
            }
        }
        server.currentMenu = null
        kind = ""
        station = null
    }

    private fun open(openedKind: String, content: Array<McItemStack>) {
        kind = openedKind
        slots = content
        server.currentMenu = object : ContainerMenu {
            override val slots: List<Slot> get() = server.menuSlots(this@MockSmpMenus.slots.asList())
            override val carried: ItemStack get() = ItemStack.EMPTY
        }
    }

    private fun teleportRandomly() {
        server.currentMenu = null
        val nearWild = server.wildLanding.closerToCenterThan(server.mcPlayer.position().toAgent(), 80.0)
        val destination = if (nearWild || rtpCount++ > 0) server.evacLanding else server.wildLanding
        server.startWarmup(Vec3.atBottomCenterOf(destination))
    }

    private fun matching(listingKind: String): List<Listing> {
        val source = if (listingKind == "ah-items") ListingSource.AUCTION else ListingSource.SHOP
        return server.listings.filter { it.source == source && (category == null || it.category == category) }
    }

    private fun openListings(listingKind: String, number: Int = 1, ofCategory: String? = null) {
        page = number
        category = ofCategory
        val stacks = matching(listingKind).map { listing ->
            val quote = server.sellQuotes.firstOrNull { it.item == listing.stack.item }
            val lore = listOfNotNull(
                "§aPrice: §f$${listing.price}",
                "§7Seller: §e${listing.seller}".takeIf { listing.seller.isNotEmpty() },
                quote?.takeIf { listing.source == ListingSource.SHOP }?.let { "§eSell: §a$${it.unitPrice} each" },
            )
            listing.stack.toMinecraft().copy().labelled("§b${listing.id}", lore)
        }
        open(listingKind, paged(stacks, listingsPerPage.coerceIn(1, 16)))
    }

    private fun openOrders(number: Int = 1) {
        page = number
        val stacks = server.buyOrders.filter { it.remaining > 0 }.map { order ->
            val lore = listOf(
                "§aEach: §f$${order.unitPrice}",
                "§7Delivered: §e0/${order.remaining}",
                "§7Buyer: §f${order.buyer.ifEmpty { "Buyer" }}",
            )
            named(order.item, "§aOrder ${order.id}", lore = lore)
        }
        open("orders-list", paged(stacks, 2))
    }

    private fun paged(stacks: List<McItemStack>, perPage: Int): Array<McItemStack> {
        val content = grid(stacks.drop((page - 1) * perPage).take(perPage)) { it }
        if (stacks.size > page * perPage) content[26] = named(Items.ARROW, "§eNext Page")
        return content
    }

    private fun take(slot: Int) {
        val stack = slots[slot]
        if (stack.isEmpty) return
        if (kind == "orders-claim") server.market.claim(stack)
        server.mcPlayer.inventory.add(stack.copy())
        slots[slot] = McItemStack.EMPTY
    }

    private fun put(inventorySlot: Int) {
        val stack = server.mcPlayer.inventory.getItem(inventorySlot)
        val free = slots.indexOfFirst { it.isEmpty }
        if (free < 0 || stack.isEmpty) return
        slots[free] = stack.copy()
        server.mcPlayer.inventory.setItem(inventorySlot, McItemStack.EMPTY)
    }

    private fun pressListing(clicked: McItemStack, label: String) {
        if ("Next" in label) return openListings(kind, page + 1, category)
        val listings = matching(kind)
        selectedListing = listings.firstOrNull { it.id == label }
            ?: listings.firstOrNull { it.stack.item == clicked.item.toAgent() }
            ?: return
        open("buy-confirm", containerOf(13 to named(Items.EMERALD, "§aConfirm")))
    }

    private fun finishPurchase() {
        val listing = selectedListing ?: return
        selectedListing = null
        server.currentMenu = null
        if (listing.id in server.market.racedListingIds) {
            server.listings.remove(listing)
            server.chat.emitMessage("§cListing already sold!")
            return
        }
        if (server.balance < listing.price) return
        server.balance -= listing.price
        if (listing.source == ListingSource.AUCTION) {
            server.flipSpent += listing.price
            server.listings.remove(listing)
        } else {
            server.shopSpent += listing.price
        }
        server.mcPlayer.inventory.add(listing.stack.toMinecraft().copy())
    }

    private fun pressOrder(clicked: McItemStack, label: String) {
        if ("Next" in label) return openOrders(page + 1)
        selectedOrder = server.buyOrders.firstOrNull { it.remaining > 0 && it.item == clicked.item.toAgent() } ?: return
        open("order-deliver", containerOf(CONFIRM_DELIVERY to named(Items.EMERALD, "§aConfirm")))
    }

    private fun finishOrderDelivery() {
        val order = selectedOrder ?: return
        selectedOrder = null
        server.currentMenu = null
        var delivered = 0
        for (slot in slots.indices) {
            val stack = slots[slot]
            if (slot == CONFIRM_DELIVERY || stack.isEmpty || stack.item.toAgent() != order.item) continue
            val accepted = minOf(stack.count, order.remaining - delivered)
            delivered += accepted
            stack.shrink(accepted)
            server.mcPlayer.inventory.add(stack)
            slots[slot] = McItemStack.EMPTY
        }
        if (delivered <= 0) return
        server.earn(delivered * order.unitPrice)
        server.orderRevenue += delivered * order.unitPrice
        server.buyOrders.replaceAll { if (it == order) it.copy(remaining = it.remaining - delivered) else it }
    }

    private fun settleSellMenu() {
        val payout = slots.filter { !it.isEmpty }.sumOf { stack ->
            server.sellQuotes.filter { it.item == stack.item.toAgent() }
                .maxOfOrNull { it.unitPrice * (server.multipliers[it.category] ?: 1.0) * stack.count } ?: 0.0
        }
        slots.fill(McItemStack.EMPTY)
        server.earn(payout)
        server.sellRevenue += payout
    }

    private companion object {
        private const val CONFIRM_DELIVERY = 22

        private val RTP_DIMENSIONS = listOf("Overworld", "Nether", "End")
    }
}

/**
 * @agent claude-opus-5-6
 */
internal fun emptyContainer(): Array<McItemStack> = Array(27) { McItemStack.EMPTY }

/**
 * @agent claude-opus-5-6
 */
private fun containerOf(vararg stacks: Pair<Int, McItemStack>): Array<McItemStack> =
    emptyContainer().also { for ((slot, stack) in stacks) it[slot] = stack }

/**
 * @agent claude-opus-5-6
 */
private fun List<McItemStack>.toContainer(): Array<McItemStack> =
    emptyContainer().also { forEachIndexed { slot, stack -> it[slot] = stack } }

/**
 * @agent claude-opus-5-6
 */
private fun <T> grid(entries: List<T>, stack: (T) -> McItemStack): Array<McItemStack> =
    emptyContainer().also { entries.forEachIndexed { index, entry -> it[10 + index] = stack(entry) } }

/**
 * @agent claude-opus-5-6
 */
private fun McItemStack.labelled(name: String, lore: List<String>): McItemStack = apply {
    set(DataComponents.CUSTOM_NAME, Component.literal(name))
    if (lore.isNotEmpty()) set(DataComponents.LORE, ItemLore(lore.map(Component::literal)))
}

/**
 * @agent claude-opus-5-6
 */
private fun named(item: Item, name: String, count: Int = 1, lore: List<String> = emptyList()): McItemStack =
    McItemStack(item.toMinecraft(), count).labelled(name, lore)
