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

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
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
import java.util.function.BooleanSupplier
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class MenuDriverTest {

    @BeforeTest
    fun bootstrap() {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    @Test
    fun `buyFromMenu waits for delayed populate, clicks category, pages to page 3 and confirms`() {
        val harness = MenuHarness()
        val scope = TickScope()
        var outcome: MenuOutcome? = null

        scope.launch {
            outcome = harness.agent.buyFromMenu(
                openCommand = { harness.openDelayedShop() },
                category = MenuButton.ByName("Combat"),
                target = MenuButton.ByItem(ItemMatch.of(Items.DIAMOND_SWORD)),
                spec = MenuSpec(fillGraceTicks = 10, pageDelayTicks = 3),
            )
        }
        harness.runTicks(scope, 80)

        val ok = assertIs<MenuOutcome.Succeeded>(outcome)
        assertEquals(5, ok.clicks, "category, two next pages, sword and confirm")
        assertTrue(harness.purchased)
        assertNull(harness.body.containerMenu)
    }

    @Test
    fun `buyFromMenu stops cleanly with NotFound when next page no longer changes contents`() {
        val harness = MenuHarness()
        val scope = TickScope()
        var outcome: MenuOutcome? = null

        scope.launch {
            outcome = harness.agent.buyFromMenu(
                openCommand = { harness.openStaticTwoPageMenu() },
                category = null,
                target = MenuButton.ByItem(ItemMatch.of(Items.MACE)),
                spec = MenuSpec(maxPages = 6, pageDelayTicks = 2),
            )
        }
        harness.runTicks(scope, 60)

        val notFound = assertIs<MenuOutcome.NotFound>(outcome)
        assertEquals(2, notFound.pagesScanned)
        assertNull(harness.body.containerMenu)
    }

    @Test
    fun `depositToMenu moves only matching items into sell GUI and closes cleanly`() {
        val harness = MenuHarness()
        harness.mcPlayer.inventory.setItem(0, McItemStack(Items.BAMBOO_BLOCK.toMinecraft(), 32))
        harness.mcPlayer.inventory.setItem(1, McItemStack(Items.DIAMOND_SWORD.toMinecraft(), 1))
        harness.mcPlayer.inventory.setItem(2, McItemStack(Items.BAMBOO_BLOCK.toMinecraft(), 16))
        val scope = TickScope()
        var outcome: MenuOutcome? = null

        scope.launch {
            outcome = harness.agent.depositToMenu(
                openCommand = { harness.openSellChest() },
                maxCount = 64,
                spec = MenuSpec(confirm = null),
            ) { it.item.`is`(Items.BAMBOO_BLOCK) }
        }
        harness.runTicks(scope, 40)

        val ok = assertIs<MenuOutcome.Succeeded>(outcome)
        assertEquals(48, ok.itemsMoved)
        assertEquals(48, harness.soldCount)
        assertEquals(1, harness.agent.body.player.inventory.countItem(Items.DIAMOND_SWORD))
        assertEquals(0, harness.agent.body.player.inventory.countItem(Items.BAMBOO_BLOCK))
        assertNull(harness.body.containerMenu)
    }

    @Test
    fun `fulfillOrderInMenu finds order across pages, delivers items and confirms`() {
        val harness = MenuHarness()
        harness.mcPlayer.inventory.setItem(0, McItemStack(Items.DRIED_KELP_BLOCK.toMinecraft(), 20))
        val scope = TickScope()
        var outcome: MenuOutcome? = null

        scope.launch {
            outcome = harness.agent.fulfillOrderInMenu(
                openCommand = { harness.openOrderBook() },
                order = MenuButton.ByItem(ItemMatch.of(Items.DRIED_KELP_BLOCK)),
                maxCount = 20,
                spec = MenuSpec(pageDelayTicks = 2),
            ) { it.item.`is`(Items.DRIED_KELP_BLOCK) }
        }
        harness.runTicks(scope, 60)

        val ok = assertIs<MenuOutcome.Succeeded>(outcome)
        assertEquals(20, ok.itemsMoved)
        assertEquals(20, harness.orderDelivered)
        assertNull(harness.body.containerMenu)
    }

    @Test
    fun `combat abort interrupts menu and guarantees container is closed`() {
        val harness = MenuHarness()
        val scope = TickScope()
        var aborted = false
        var outcome: MenuOutcome? = null

        scope.launch {
            outcome = harness.agent.buyFromMenu(
                openCommand = { harness.openDelayedShop() },
                category = MenuButton.ByName("Combat"),
                target = MenuButton.ByItem(ItemMatch.of(Items.DIAMOND_SWORD)),
                spec = MenuSpec(fillGraceTicks = 10, pageDelayTicks = 4),
                abort = BooleanSupplier { aborted },
            )
        }
        repeat(6) {
            harness.tick(scope)
        }
        aborted = true
        harness.runTicks(scope, 20)

        assertIs<MenuOutcome.Interrupted>(outcome)
        assertNull(harness.body.containerMenu)
    }

    @Test
    fun `ByListing uses MenuSpec prices, rejects unreadable prices and matches currency`() {
        val parser = PriceParser(currencies = setOf("coins"), secondaryCurrencies = setOf("shards"))
        val spec = MenuSpec(confirm = null, pageDelayTicks = 2, prices = parser)
        val button = MenuButton.ByListing(ItemMatch.of(Items.DIAMOND_SWORD), maxPrice = 500.0)

        val rejected = MenuHarness()
        val scope = TickScope()
        var outcome: MenuOutcome? = null
        scope.launch {
            outcome = rejected.agent.buyFromMenu(
                openCommand = {
                    rejected.openListings(
                        10 to listOf("§aPrice: §f50000 coins"),
                        11 to listOf("§aPrice: §funknown"),
                        12 to listOf("§aPrice: §f400 shards"),
                    )
                },
                category = null,
                target = button,
                spec = spec,
            )
        }
        rejected.runTicks(scope, 40)
        assertIs<MenuOutcome.NotFound>(outcome)
        assertEquals(emptyList(), rejected.clickedSlots)

        val matched = MenuHarness()
        var matchedOutcome: MenuOutcome? = null
        scope.launch {
            matchedOutcome = matched.agent.buyFromMenu(
                openCommand = {
                    matched.openListings(
                        10 to listOf("§aPrice: §f50000 coins"),
                        11 to listOf("§aPrice: §funknown"),
                        12 to listOf("§aPrice: §f400 shards"),
                        13 to listOf("§aPrice: §f400 coins"),
                    )
                },
                category = null,
                target = button,
                spec = spec,
            )
        }
        matched.runTicks(scope, 40)
        assertIs<MenuOutcome.Succeeded>(matchedOutcome)
        assertEquals(listOf(13), matched.clickedSlots)
    }

    private class MenuHarness {
        private val world = TestWorld.flat()
        private val level = TestLevel(world)
        val mcPlayer: McPlayer = level.player(Vec3(0.5, 1.0, 0.5))
        private var delayPopulateAt = -1
        private var currentTick = 0
        private var screenKind = ""
        private var page = 1
        var purchased = false
        var soldCount = 0
        var orderDelivered = 0
        val clickedSlots = ArrayList<Int>()
        private var menuSlots = Array<ItemStack>(27) { ItemStack.EMPTY }
        private var closeTriggersSell = false

        val body: AgentBody = object : AgentBody by FakeAgentBody(TestBody(mcPlayer)) {
            override var containerMenu: ContainerMenu? = null

            override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) {
                handleClick(containerSlot, type)
            }

            override fun closeContainer() {
                if (closeTriggersSell) {
                    soldCount += menuSlots.sumOf { if (it.isEmpty) 0 else it.count }
                    closeTriggersSell = false
                }
                containerMenu = null
            }
        }

        val agent: Agent = Agent(body, Navigator(body), Skills())

        fun runTicks(scope: TickScope, count: Int) {
            repeat(count) { tick(scope) }
        }

        fun tick(scope: TickScope) {
            currentTick++
            if (currentTick == delayPopulateAt && screenKind == "shop-root") {
                menuSlots[11] = named(Items.IRON_SWORD, "§cCombat", listOf("§7Weapons & Armor"))
            }
            agent.tick()
            scope.tick()
        }

        fun openDelayedShop() {
            screenKind = "shop-root"
            page = 1
            menuSlots = Array(27) { ItemStack.EMPTY }
            delayPopulateAt = currentTick + 4
            openCurrentMenu()
        }

        fun openStaticTwoPageMenu() {
            screenKind = "two-page"
            page = 1
            populateTwoPage()
            openCurrentMenu()
        }

        fun openSellChest() {
            screenKind = "sell"
            closeTriggersSell = true
            menuSlots = Array(27) { ItemStack.EMPTY }
            openCurrentMenu()
        }

        fun openOrderBook() {
            screenKind = "orders"
            page = 1
            menuSlots = Array(27) { ItemStack.EMPTY }
            menuSlots[26] = named(Items.ARROW, "§eNext Page")
            openCurrentMenu()
        }

        fun openListings(vararg offers: Pair<Int, List<String>>) {
            screenKind = "listings"
            menuSlots = Array(27) { ItemStack.EMPTY }
            for ((slot, lore) in offers) {
                menuSlots[slot] = named(Items.DIAMOND_SWORD, "§bOffer $slot", lore)
            }
            openCurrentMenu()
        }

        private fun openCurrentMenu() {
            val menu = object : ContainerMenu {
                override val slots: List<Slot>
                    get() = buildList {
                        val topSlots = menuSlots
                        for (i in topSlots.indices) {
                            add(TestSlot(i, topSlots[i], false, i))
                        }
                        for (invSlot in 0 until 36) {
                            val stack = mcPlayer.inventory.getItem(invSlot).toAgent()
                            add(TestSlot(topSlots.size + invSlot, stack, true, invSlot))
                        }
                    }
                override val carried: ItemStack get() = ItemStack.EMPTY
            }
            (body as Any).javaClass.getMethod("setContainerMenu", ContainerMenu::class.java).invoke(body, menu)
        }

        private fun handleClick(slotIndex: Int, type: ContainerInput) {
            if (type == ContainerInput.QUICK_MOVE && slotIndex >= menuSlots.size) {
                quickMoveFromPlayer(slotIndex - menuSlots.size)
                return
            }
            val clicked = menuSlots.getOrNull(slotIndex) ?: return
            val label = clicked.hoverName?.let(PriceParser::stripFormatting).orEmpty()
            when (screenKind) {
                "shop-root", "shop-combat", "shop-confirm" -> handleShopClick(clicked, label)
                "two-page" -> if (label.contains("Next") && page < 2) {
                    page++
                    populateTwoPage()
                }
                "orders", "order-deliver" -> handleOrderClick(clicked, label)
                "listings" -> {
                    clickedSlots += slotIndex
                    body.closeContainer()
                }
            }
        }

        private fun quickMoveFromPlayer(invSlot: Int) {
            val stack = mcPlayer.inventory.getItem(invSlot)
            val free = menuSlots.indexOfFirst { it.isEmpty }
            if (!stack.isEmpty && free >= 0) {
                menuSlots[free] = stack.copy().toAgent()
                mcPlayer.inventory.setItem(invSlot, McItemStack.EMPTY)
            }
        }

        private fun handleShopClick(clicked: ItemStack, label: String) {
            when (screenKind) {
                "shop-root" -> if (label.contains("Combat")) {
                    screenKind = "shop-combat"
                    page = 1
                    populateCombatPage()
                }
                "shop-combat" -> when {
                    label.contains("Next") -> {
                        page++
                        populateCombatPage()
                    }
                    clicked.`is`(Items.DIAMOND_SWORD) -> {
                        screenKind = "shop-confirm"
                        menuSlots = Array(27) { ItemStack.EMPTY }
                        menuSlots[13] = named(Items.EMERALD, "§a§lConfirm Purchase")
                    }
                }
                "shop-confirm" -> if (label.contains("Confirm")) {
                    purchased = true
                    body.closeContainer()
                }
            }
        }

        private fun handleOrderClick(clicked: ItemStack, label: String) {
            when (screenKind) {
                "orders" -> when {
                    label.contains("Next") -> {
                        page++
                        menuSlots = Array(27) { ItemStack.EMPTY }
                        val orderStack = named(
                            Items.DRIED_KELP_BLOCK,
                            "§bOrder: Dried Kelp Block",
                            listOf("§a$150 each"),
                        )
                        menuSlots[10] = orderStack
                    }
                    clicked.`is`(Items.DRIED_KELP_BLOCK) -> {
                        screenKind = "order-deliver"
                        menuSlots = Array(27) { ItemStack.EMPTY }
                        menuSlots[22] = named(Items.EMERALD, "§aConfirm Delivery")
                    }
                }
                "order-deliver" -> if (label.contains("Confirm")) {
                    orderDelivered += menuSlots.filterIndexed { idx, s -> idx != 22 && !s.isEmpty }.sumOf { it.count }
                    body.closeContainer()
                }
            }
        }

        private fun populateCombatPage() {
            menuSlots = Array(27) { ItemStack.EMPTY }
            when (page) {
                1 -> menuSlots[10] = named(Items.STONE_SWORD, "Stone Sword")
                2 -> menuSlots[10] = named(Items.IRON_SWORD, "Iron Sword")
                else -> menuSlots[12] = named(Items.DIAMOND_SWORD, "Diamond Sword")
            }
            if (page < 3) menuSlots[26] = named(Items.ARROW, "§eNext Page")
        }

        private fun populateTwoPage() {
            menuSlots = Array(27) { ItemStack.EMPTY }
            menuSlots[10] = named(if (page == 1) Items.WHEAT else Items.CARROT, "Page $page")
            menuSlots[26] = named(Items.ARROW, "§eNext Page")
        }

        private fun named(item: Item, name: String, lore: List<String> = emptyList()): ItemStack {
            val stack = McItemStack(item.toMinecraft(), 1)
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(name))
            if (lore.isNotEmpty()) {
                stack.set(DataComponents.LORE, ItemLore(lore.map(Component::literal)))
            }
            return stack.toAgent()
        }
    }

    private class TestSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot
}
