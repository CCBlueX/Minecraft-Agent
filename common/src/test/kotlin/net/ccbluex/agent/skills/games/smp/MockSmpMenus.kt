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
import net.ccbluex.agent.skills.market.stripFormatting
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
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
 */
internal class MockSmpMenus(private val server: MockSmpServer) {

    private var openMenuKind = ""
    private var openMenuPage = 1
    private var openMenuCategory: String? = null
    private var selectedListing: Listing? = null
    private var selectedOrder: BuyOrder? = null
    private var openChestPos: BlockPos? = null
    private var menuSlots = Array(27) { McItemStack.EMPTY }
    private val furnace = MockSmpFurnace(server)
    private val brewing = MockSmpBrewing(server)
    private var rtpCount = 0
    internal var listingsPerPage: Int = 2

    fun furnaceState(): MockSmpFurnace = furnace

    fun openBrewingMenu() {
        openMenuKind = "brewing"
        server.currentMenu = brewing.open()
    }
    fun openMerchantMenu(villagerId: Int) {
        openMenuKind = "merchant"
        server.currentMenu = server.round10.openMerchant(villagerId)
    }
    fun openAnvilMenu() {
        openMenuKind = "anvil"
        server.currentMenu = server.round10.openAnvil()
    }

    fun openSmithingMenu() {
        openMenuKind = "smithing"
        server.currentMenu = server.round11.openSmithing()
    }

    fun openEnchantingMenu() {
        openMenuKind = "enchanting"
        server.currentMenu = server.round11.openEnchanting()
    }

    fun openGrindstoneMenu() {
        openMenuKind = "grindstone"
        server.currentMenu = server.round12.openGrindstone()
    }

    fun openFurnaceMenu(isSmoker: Boolean, pos: BlockPos? = null) {
        openMenuKind = "furnace"
        server.currentMenu = furnace.open(isSmoker, pos)
    }
    fun openCraftingMenu() {
        openMenuKind = "crafting"
        server.round3.openCraftingMenu()
    }
    fun openShulkerContainer(pos: BlockPos) {
        menuSlots = server.round3.shulkerContainers.computeIfAbsent(pos) { emptyContainer() }
        openMenuKind = "shulker"
        openChestPos = pos
        openMenu()
    }
    fun tickSmelting() {
        furnace.tick()
        brewing.tick()
    }
    fun openWorldContainer(pos: BlockPos, isChest: Boolean) {
        menuSlots = if (isChest) {
            server.chests.computeIfAbsent(pos) { emptyContainer() }
        } else {
            server.graveLoot[pos] ?: emptyContainer()
        }
        openMenuKind = if (isChest) "chest" else "grave-loot"
        openChestPos = pos
        openMenu()
    }
    fun openRtpDimensionMenu() {
        openEmptyMenu("rtp")
        menuSlots[11] = namedStack(Items.OAK_LOG, "§aOverworld")
        menuSlots[13] = namedStack(Items.END_STONE, "§eEnd")
        menuSlots[15] = namedStack(Items.OBSIDIAN, "§cNether")
    }
    fun openSellMenu() = openEmptyMenu("sell")
    private fun openEmptyMenu(kind: String) {
        openMenuKind = kind
        menuSlots = emptyContainer()
        openMenu()
    }

    fun openShopMenu() {
        openMenuKind = "shop-categories"
        openMenuPage = 1
        openMenuCategory = null
        menuSlots = emptyContainer()
        val categories = server.listings.filter { it.source == ListingSource.SHOP }
            .mapNotNull { it.category }.distinct()
        if (categories.isEmpty()) {
            openMenuKind = "shop-items"
            populateShopItemsOrQuotes()
        } else {
            categories.forEachIndexed { i, cat -> menuSlots[10 + i] = namedStack(Items.CHEST, "§e$cat") }
        }
        openMenu()
    }

    private fun populateShopItemsOrQuotes() {
        if (server.listings.any { it.source == ListingSource.SHOP }) {
            return populateListingPage(ListingSource.SHOP, null)
        }
        menuSlots = emptyContainer()
        server.sellQuotes.take(14).forEachIndexed { idx, quote ->
            val stack = McItemStack(quote.item.toMinecraft(), 1)
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("§e${quote.item.id}"))
            stack.set(DataComponents.LORE, ItemLore(listOf(Component.literal("§eSell: §a$${quote.unitPrice} each"))))
            menuSlots[10 + idx] = stack
        }
    }

    private fun emptyContainer(): Array<McItemStack> = Array(27) { McItemStack.EMPTY }

    fun openAuctionMenu() {
        openMenuKind = "ah-items"
        openMenuPage = 1
        populateListingPage(ListingSource.AUCTION, null)
        openMenu()
    }
    fun openAuctionManageMenu() { openEmptyMenu("ah-manage"); server.round4.populateManageMenu(menuSlots) }
    fun openOrdersMenu() { openMenuKind = "orders-list"; openMenuPage = 1; populateOrdersPage(); openMenu() }
    fun openOrdersClaimMenu() { openEmptyMenu("orders-claim"); server.round7.populateClaimMenu(menuSlots) }
    fun openEnderChestMenu() { openMenuKind = "ec"; menuSlots = server.enderChest; openMenu() }
    fun openGravesMenu() {
        openEmptyMenu("graves-list")
        if (server.activeGrave != null) menuSlots[13] = namedStack(Items.CHEST, "§6Grave #1")
    }

    fun handleClick(slotIndex: Int, button: Int, type: ContainerInput) {
        if (handleStationClick(slotIndex, button, type)) return
        if (type == ContainerInput.QUICK_MOVE) return handleQuickMove(slotIndex)
        val clicked = menuSlots.getOrNull(slotIndex) ?: return
        val label = clicked.hoverName.string.let(::stripFormatting)
        when (openMenuKind) {
            "rtp" -> handleRtpClick(label)
            "graves-list" -> handleGravesListClick(label)
            "graves-confirm" -> if (label.contains("Teleport")) {
                server.currentMenu = null
                server.activeGrave?.let { server.startWarmup(Vec3.atBottomCenterOf(it.pos)) }
            }
            "shop-categories" -> openShopCategory(label)
            "shop-items", "ah-items" -> handleListingClick(clicked, label)
            "buy-confirm" -> if (label.contains("Confirm")) finishPurchase()
            "orders-list" -> handleOrderListClick(clicked, label)
            "order-deliver" -> if (label.contains("Confirm")) finishOrderDelivery()
        }
    }

    private fun handleStationClick(slotIndex: Int, button: Int, type: ContainerInput): Boolean {
        when (openMenuKind) {
            "furnace" -> furnace.handleClick(slotIndex, button, type)
            "brewing" -> brewing.handleClick(slotIndex, button, type)
            "merchant" -> server.round10.handleMerchantClick(slotIndex, type)
            "anvil" -> server.round10.handleAnvilClick(slotIndex, type)
            "smithing" -> server.round11.handleSmithingClick(slotIndex, type)
            "enchanting" -> server.round11.handleEnchantingClick(slotIndex, type)
            "grindstone" -> server.round12.handleGrindstoneClick(slotIndex, type)
            "crafting" -> server.round3.handleCraftingClick(slotIndex, button, type)
            "ah-manage" -> menuSlots.getOrNull(slotIndex)?.let(server.round4::reclaimOwnAuction)
            else -> return false
        }
        return true
    }

    private fun handleRtpClick(label: String) {
        if (!label.contains("Overworld") && !label.contains("Nether") && !label.contains("End")) return
        server.currentMenu = null
        val nearWild = server.wildLanding.closerToCenterThan(server.mcPlayer.position().toAgent(), 80.0)
        val dest = if (nearWild || rtpCount++ > 0) server.evacLanding else server.wildLanding
        server.startWarmup(Vec3.atBottomCenterOf(dest))
    }

    private fun handleGravesListClick(label: String) {
        if (!label.contains("Grave")) return
        openMenuKind = "graves-confirm"
        menuSlots = Array(27) { McItemStack.EMPTY }.also { it[13] = namedStack(Items.ENDER_PEARL, "§aTeleport") }
        openMenu()
    }

    private fun openShopCategory(label: String) {
        openMenuCategory = label
        openMenuKind = "shop-items"
        openMenuPage = 1
        populateListingPage(ListingSource.SHOP, openMenuCategory)
        openMenu()
    }

    fun handleClose() {
        if (openMenuKind == "crafting") server.round3.closeCrafting()
        if (openMenuKind == "brewing") brewing.close()
        if (openMenuKind == "merchant") server.round10.closeMerchant()
        if (openMenuKind == "anvil") server.round10.closeAnvil()
        if (openMenuKind == "smithing") server.round11.closeSmithing()
        if (openMenuKind == "enchanting") server.round11.closeEnchanting()
        if (openMenuKind == "grindstone") server.round12.closeGrindstone()
        if (openMenuKind == "sell") settleSellMenu()
        if (openMenuKind == "grave-loot") {
            openChestPos?.takeIf { menuSlots.all { s -> s.isEmpty } }?.let { pos ->
                server.world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
                server.graveLoot.remove(pos)
            }
        }
        server.currentMenu = null
        openMenuKind = ""
        openChestPos = null
    }

    private fun openMenu() {
        server.currentMenu = object : ContainerMenu {
            override val slots: List<Slot>
                get() = buildList {
                    for (i in menuSlots.indices) add(SimpleSlot(i, menuSlots[i].toAgent(), false, i))
                    for (inv in 0 until 36) {
                        val stack = server.mcPlayer.inventory.getItem(inv).toAgent()
                        add(SimpleSlot(menuSlots.size + inv, stack, true, inv))
                    }
                }
            override val carried: ItemStack get() = ItemStack.EMPTY
        }
    }

    private fun populateListingPage(source: ListingSource, category: String?) {
        menuSlots = emptyContainer()
        val matching = server.listings.filter { it.source == source && (category == null || it.category == category) }
        val perPage = listingsPerPage.coerceIn(1, 16)
        matching.drop((openMenuPage - 1) * perPage).take(perPage).forEachIndexed { idx, listing ->
            val stack = listing.stack.toMinecraft().copy()
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("§b${listing.id}"))
            val loreLines = buildList {
                add(Component.literal("§aPrice: §f$${listing.price}"))
                if (listing.seller.isNotEmpty()) add(Component.literal("§7Seller: §e${listing.seller}"))
                val sellQuote = server.sellQuotes.firstOrNull { it.item == listing.stack.item }
                if (source == ListingSource.SHOP && sellQuote != null) {
                    add(Component.literal("§eSell: §a$${sellQuote.unitPrice} each"))
                }
            }
            stack.set(DataComponents.LORE, ItemLore(loreLines))
            menuSlots[10 + idx] = stack
        }
        if (matching.size > openMenuPage * perPage) menuSlots[26] = namedStack(Items.ARROW, "§eNext Page")
    }

    private fun populateOrdersPage() {
        menuSlots = emptyContainer()
        val active = server.buyOrders.filter { it.remaining > 0 }
        active.drop((openMenuPage - 1) * 2).take(2).forEachIndexed { idx, order ->
            val stack = McItemStack(order.item.toMinecraft(), 1)
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("§aOrder ${order.id}"))
            val loreLines = listOf(
                Component.literal("§aEach: §f$${order.unitPrice}"),
                Component.literal("§7Delivered: §e0/${order.remaining}"),
                Component.literal("§7Buyer: §f${order.buyer.ifEmpty { "Buyer" }}"),
            )
            stack.set(DataComponents.LORE, ItemLore(loreLines))
            menuSlots[10 + idx] = stack
        }
        if (active.size > openMenuPage * 2) menuSlots[26] = namedStack(Items.ARROW, "§eNext Page")
    }

    private fun handleQuickMove(slotIndex: Int) {
        if (slotIndex < menuSlots.size) {
            val stack = menuSlots[slotIndex]
            if (!stack.isEmpty) {
                server.mcPlayer.inventory.add(stack.copy())
                menuSlots[slotIndex] = McItemStack.EMPTY
                if (openMenuKind == "orders-claim") server.round7.consumeClaimedStack(stack)
            }
            return
        }
        val invSlot = slotIndex - menuSlots.size
        val stack = server.mcPlayer.inventory.getItem(invSlot)
        val free = menuSlots.indices.firstOrNull { i ->
            menuSlots[i].isEmpty && !(openMenuKind == "order-deliver" && i == 22)
        } ?: return
        if (!stack.isEmpty) {
            menuSlots[free] = stack.copy()
            server.mcPlayer.inventory.setItem(invSlot, McItemStack.EMPTY)
        }
    }

    private fun handleListingClick(clicked: McItemStack, label: String) {
        val source = if (openMenuKind == "ah-items") ListingSource.AUCTION else ListingSource.SHOP
        if (label.contains("Next")) {
            openMenuPage++
            populateListingPage(source, openMenuCategory)
            return openMenu()
        }
        val matching = server.listings.filter {
            it.source == source && (openMenuCategory == null || it.category == openMenuCategory)
        }
        val listing = matching.firstOrNull { it.id == label }
            ?: matching.firstOrNull { it.stack.item == clicked.item.toAgent() }
            ?: return
        selectedListing = listing
        openMenuKind = "buy-confirm"
        menuSlots = emptyContainer().also { it[13] = namedStack(Items.EMERALD, "§aConfirm") }
        openMenu()
    }

    private fun finishPurchase() {
        val listing = selectedListing ?: return
        selectedListing = null
        if (listing.id in server.round3.racedListingIds) {
            server.listings.remove(listing)
            server.round3.emitMessage("§cListing already sold!")
            server.currentMenu = null
            return
        }
        if (server.balance >= listing.price) {
            server.balance -= listing.price
            if (listing.source == ListingSource.AUCTION) {
                server.flipSpent += listing.price
                server.listings.remove(listing)
            } else {
                server.shopSpent += listing.price
            }
            server.mcPlayer.inventory.add(listing.stack.toMinecraft().copy())
        }
        server.currentMenu = null
    }

    private fun handleOrderListClick(clicked: McItemStack, label: String) {
        if (label.contains("Next")) {
            openMenuPage++
            populateOrdersPage()
            return openMenu()
        }
        val order = server.buyOrders.firstOrNull { it.remaining > 0 && it.item == clicked.item.toAgent() } ?: return
        selectedOrder = order
        openMenuKind = "order-deliver"
        menuSlots = emptyContainer().also { it[22] = namedStack(Items.EMERALD, "§aConfirm") }
        openMenu()
    }

    private fun finishOrderDelivery() {
        val order = selectedOrder ?: return
        selectedOrder = null
        var delivered = 0
        for (idx in menuSlots.indices) {
            if (idx == 22) continue
            val stack = menuSlots[idx]
            if (!stack.isEmpty && stack.item.toAgent() == order.item) {
                val accepted = minOf(stack.count, order.remaining - delivered)
                delivered += accepted
                val leftover = stack.count - accepted
                if (leftover > 0) server.mcPlayer.inventory.add(McItemStack(stack.item, leftover))
                menuSlots[idx] = McItemStack.EMPTY
            }
        }
        if (delivered > 0) {
            val payout = delivered * order.unitPrice
            server.balance += payout
            server.totalEarned += payout
            server.orderRevenue += payout
            val idx = server.buyOrders.indexOf(order)
            if (idx >= 0) server.buyOrders[idx] = order.copy(remaining = order.remaining - delivered)
        }
        server.currentMenu = null
    }

    private fun settleSellMenu() {
        var payout = 0.0
        for (idx in menuSlots.indices) {
            val stack = menuSlots[idx]
            if (stack.isEmpty) continue
            val item = stack.item.toAgent()
            val quote = server.sellQuotes.filter { it.item == item }
                .maxOfOrNull { it.unitPrice * (server.multipliers[it.category] ?: 1.0) } ?: 0.0
            payout += quote * stack.count
            menuSlots[idx] = McItemStack.EMPTY
        }
        server.balance += payout
        server.totalEarned += payout
        server.sellRevenue += payout
    }

    private fun namedStack(item: Item, name: String): McItemStack =
        McItemStack(item.toMinecraft(), 1).apply { set(DataComponents.CUSTOM_NAME, Component.literal(name)) }

    private class SimpleSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
