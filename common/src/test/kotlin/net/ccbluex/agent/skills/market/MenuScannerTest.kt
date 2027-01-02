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

import kotlin.test.assertNotEquals
import kotlinx.coroutines.launch
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.smp.samplePrices
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.component.ItemLore
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class MenuScannerTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `reads every page of an auction menu once when the last page leads back to the first`() {
        val harness = ScannerHarness()
        val scope = TickScope()
        var result: ScanResult<Listing>? = null

        scope.launch {
            val spec = MenuSpec(maxPages = 8, pageDelayTicks = 2, prices = samplePrices)
            result = harness.agent.scanMenu({ harness.openCircularAuctionMenu() }, spec) { menu, _ ->
                MenuScanner(spec).listings(menu, ListingSource.AUCTION)
            }
        }
        harness.runTicks(scope, 80)

        val scan = assertNotNull(result)
        assertTrue(scan.completed)
        assertEquals(2, scan.pagesScanned, "must stop on page 2 when page 3 wraps back to page 1")
        assertEquals(3, scan.entries.size)
        assertEquals(1_200.0, scan.entries[0].price, 1e-6)
        assertEquals(16, scan.entries[0].stack.count)
        assertEquals("MerchantA", scan.entries[0].seller)
        assertEquals(4_500.0, scan.entries[1].price, 1e-6)
        assertEquals(2_200.0, scan.entries[2].price, 1e-6)
        assertNull(harness.body.containerMenu, "menu closed after scan")
    }

    @Test
    fun `reads buy orders across pages and what the shop pays`() {
        val harness = ScannerHarness()
        val scope = TickScope()
        var orderResult: ScanResult<BuyOrder>? = null
        var quoteResult: ScanResult<SellQuote>? = null

        scope.launch {
            val spec = MenuSpec(maxPages = 5, pageDelayTicks = 2)
            orderResult = harness.agent.scanMenu({ harness.openPagedOrders() }, spec) { menu, _ ->
                MenuScanner(spec).buyOrders(menu)
            }
            quoteResult = harness.agent.scanMenu({ harness.openShopQuotes() }, spec) { menu, _ ->
                MenuScanner(spec).sellQuotes(menu, "crops")
            }
        }
        harness.runTicks(scope, 100)

        val orders = assertNotNull(orderResult)
        assertEquals(2, orders.pagesScanned)
        assertEquals(2, orders.entries.size)
        assertEquals(260.0, orders.entries[0].unitPrice, 1e-6)
        assertEquals(64, orders.entries[0].remaining)
        assertEquals(150.0, orders.entries[1].unitPrice, 1e-6)
        assertEquals(40, orders.entries[1].remaining)

        val quotes = assertNotNull(quoteResult)
        assertEquals(1, quotes.pagesScanned)
        assertEquals(2, quotes.entries.size)
        assertEquals(18.0, quotes.entries[0].unitPrice, 1e-6)
        assertEquals("crops", quotes.entries[0].category)
        assertEquals(50.0, quotes.entries[1].unitPrice, 1e-6)
        assertNull(harness.body.containerMenu)
    }

    @Test
    fun `withdrawFromMenu pulls matching stacks into player inventory and closes container`() {
        val harness = ScannerHarness()
        val scope = TickScope()
        var outcome: MenuOutcome? = null

        scope.launch {
            outcome = harness.agent.withdrawFromMenu(
                openCommand = { harness.openStashChest() },
                maxCount = 24,
                spec = MenuSpec(confirm = null, pageDelayTicks = 2),
            ) { it.item.`is`(Items.DIAMOND) }
        }
        harness.runTicks(scope, 40)

        val ok = assertIs<MenuOutcome.Succeeded>(outcome)
        assertEquals(16, ok.itemsMoved)
        assertEquals(16, harness.agent.body.player.inventory.countItem(Items.DIAMOND))
        assertEquals(0, harness.agent.body.player.inventory.countItem(Items.COBBLESTONE))
        assertNull(harness.body.containerMenu)
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `an offer has its own id, wherever in the menu it stands`() {
        val harness = ScannerHarness()
        val scanner = MenuScanner(MenuSpec(prices = samplePrices))
        fun listing(slot: Int, seller: String, price: String) =
            scanner.listings(harness.open(slot, "§aPrice: §f$price", "§7Seller: §e$seller")).single().id
        fun order(slot: Int, buyer: String, delivered: Int) = scanner.buyOrders(
            harness.open(slot, "§aEach: §f$260", "§7Delivered: §e$delivered/128", "§7Buyer: §f$buyer"),
        ).single().id

        assertNotEquals(listing(10, "Ann", "$1,000"), listing(10, "Ben", "$900"))
        assertEquals(listing(10, "Ann", "$1,000"), listing(12, "Ann", "$1,000"))
        assertNotEquals(order(10, "Ann", 0), order(10, "Ben", 0))
        assertEquals(order(10, "Ann", 0), order(11, "Ann", 64), "delivering made it another order")
    }

    private class ScannerHarness {
        private val world = TestWorld.flat()
        private val level = TestLevel(world)
        val mcPlayer: McPlayer = level.player(Vec3(0.5, 1.0, 0.5))
        private var mode = ""
        private var page = 1
        private var top = Array<ItemStack>(27) { ItemStack.EMPTY }

        val body: AgentBody = object : AgentBody by FakeAgentBody(TestBody(mcPlayer)) {
            override var containerMenu: ContainerMenu? = null

            override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) {
                if (type == ContainerInput.QUICK_MOVE && containerSlot < top.size) {
                    val stack = top[containerSlot]
                    if (!stack.isEmpty) {
                        mcPlayer.inventory.add(stack.toMinecraft().copy())
                        top[containerSlot] = ItemStack.EMPTY
                    }
                    return
                }
                val clicked = top.getOrNull(containerSlot) ?: return
                val label = clicked.hoverName?.let(PriceParser::stripFormatting).orEmpty()
                if ("Next" in label) advancePage()
            }

            override fun closeContainer() {
                containerMenu = null
            }
        }

        val agent: Agent = Agent(body, Navigator(body), Skills())

        fun runTicks(scope: TickScope, count: Int) {
            repeat(count) {
                agent.tick()
                scope.tick()
            }
        }

        fun openCircularAuctionMenu() {
            mode = "ah-circular"
            page = 1
            renderCircularAhPage()
            openCurrentMenu()
        }

        fun openPagedOrders() {
            mode = "orders"
            page = 1
            renderOrdersPage()
            openCurrentMenu()
        }

        fun openShopQuotes() {
            mode = "shop-quotes"
            page = 1
            top = Array(27) { ItemStack.EMPTY }
            top[0] = stack(Items.COBBLESTONE, 1, "§7Close")
            top[10] = stack(Items.SUGAR_CANE, 1, "§aSugar Cane", listOf("§eSell: §f$18 each"))
            top[11] = stack(Items.BAMBOO_BLOCK, 1, "§eBamboo Block", listOf("§aBuy: §f$120", "§eSell: §f$50 each"))
            openCurrentMenu()
        }

        fun open(slot: Int, vararg lore: String): ContainerMenu {
            top = Array(27) { ItemStack.EMPTY }
            top[slot] = stack(Items.DRIED_KELP_BLOCK, 16, "§aKelp", lore.toList())
            openCurrentMenu()
            return checkNotNull(body.containerMenu)
        }

        fun openStashChest() {
            mode = "stash"
            top = Array(27) { ItemStack.EMPTY }
            top[0] = McItemStack(Items.DIAMOND.toMinecraft(), 16).toAgent()
            top[1] = McItemStack(Items.COBBLESTONE.toMinecraft(), 32).toAgent()
            openCurrentMenu()
        }

        private fun advancePage() {
            when (mode) {
                "ah-circular" -> {
                    page = if (page == 1) 2 else 1
                    renderCircularAhPage()
                }
                "orders" -> if (page < 2) {
                    page++
                    renderOrdersPage()
                }
            }
        }

        private fun renderCircularAhPage() {
            top = Array(27) { ItemStack.EMPTY }
            top[0] = stack(Items.COMPASS, 1, "§7Sort: Lowest Price", listOf("§8Click to cycle"))
            if (page == 1) {
                top[10] = stack(
                    Items.DRIED_KELP_BLOCK,
                    16,
                    "§x§5§5§F§F§5§5Dried Kelp Bundle",
                    listOf("§aPrice: §f$1.2K", "§7Seller: §eMerchantA"),
                )
                top[11] = stack(
                    Items.DIAMOND_PICKAXE,
                    1,
                    "§bEfficiency Pickaxe",
                    listOf("§aPrice: §f$4.5K", "§7Seller: §eMinerB"),
                )
            } else {
                top[10] = stack(
                    Items.BAMBOO_BLOCK,
                    32,
                    "§eBamboo Stack",
                    listOf("§aPrice: §f2,200 coins", "§7Seller: §eFarmerC"),
                )
            }
            top[26] = stack(Items.ARROW, 1, "§eNext Page")
        }

        private fun renderOrdersPage() {
            top = Array(27) { ItemStack.EMPTY }
            if (page == 1) {
                top[10] = stack(
                    Items.DRIED_KELP_BLOCK,
                    1,
                    "§aKelp Order",
                    listOf("§aEach: §f$260", "§7Delivered: §e64/128", "§7Buyer: §fRichPlayer"),
                )
                top[11] = stack(
                    Items.WHEAT,
                    1,
                    "§7Done Order",
                    listOf("§aEach: §f$100", "§7Delivered: §e64/64"),
                )
                top[26] = stack(Items.ARROW, 1, "§eNext Page")
            } else {
                top[10] = stack(
                    Items.BAMBOO_BLOCK,
                    1,
                    "§aBamboo Order",
                    listOf("§aUnit: §f$150", "§7Quantity: §e40"),
                )
            }
        }

        private fun openCurrentMenu() {
            val menu = object : ContainerMenu {
                override val slots: List<Slot>
                    get() = buildList {
                        for (i in top.indices) add(SimpleSlot(i, top[i], false, i))
                        for (inv in 0 until 36) {
                            add(SimpleSlot(top.size + inv, mcPlayer.inventory.getItem(inv).toAgent(), true, inv))
                        }
                    }
                override val carried: ItemStack get() = ItemStack.EMPTY
            }
            (body as Any).javaClass.getMethod("setContainerMenu", ContainerMenu::class.java).invoke(body, menu)
        }

        private fun stack(item: Item, count: Int, name: String, lore: List<String> = emptyList()): ItemStack {
            val raw = McItemStack(item.toMinecraft(), count)
            raw.set(DataComponents.CUSTOM_NAME, Component.literal(name))
            if (lore.isNotEmpty()) raw.set(DataComponents.LORE, ItemLore(lore.map(Component::literal)))
            return raw.toAgent()
        }
    }

    private class SimpleSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
