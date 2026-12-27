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

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import java.util.Locale
import java.util.function.BooleanSupplier
import java.util.function.Consumer

/**
 * Entries extracted while scanning one or more pages of a server chest menu.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ScanResult<T> @JvmOverloads constructor(
    public val entries: List<T>,
    public val pagesScanned: Int,
    public val completed: Boolean = true,
)

/**
 * Pure slot readers for turning an open chest [ContainerMenu]'s non-navigation slots into [Listing], [BuyOrder] and
 * [SellQuote] records using [PriceParser].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object MenuScanner {

    private val NAV_LABELS = setOf(
        "next", "next page", "previous", "previous page", "prev", "back", "go back",
        "close", "exit", "sort", "filter", "search", "refresh", "info", "help", "balance",
        "expired", "expired items", "claim", "claim all", "returns", "my auctions",
        "my listings", "active listings", "sold items", "history", "cancel",
    )

    private val EXPIRED_CUES = listOf("expired", "click to claim", "unsold", "reclaim", "return item")

    /**
     * Whether [slot] is UI chrome or a menu navigation control rather than a tradeable market entry.
     */
    @JvmStatic
    public fun isNavigationSlot(slot: Slot, spec: MenuSpec): Boolean {
        if (slot.isPlayerInventory || slot.item.isEmpty) return true
        if (spec.nextPage.matches(slot) || spec.previousPage.matches(slot)) return true
        if (spec.confirm?.matches(slot) == true) return true
        val itemId = slot.item.item.id
        if (itemId.endsWith("glass_pane")) return true
        val name = slot.item.hoverName?.let(PriceParser::stripFormatting)?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return name in NAV_LABELS || name.startsWith("page ") || name.startsWith("sort:") || name.startsWith("filter:")
    }

    /**
     * Parses every tradeable listing slot currently shown in [menu].
     */
    @JvmStatic
    @JvmOverloads
    public fun readListings(
        menu: ContainerMenu,
        source: ListingSource = ListingSource.AUCTION,
        category: String? = null,
        spec: MenuSpec = MenuSpec(),
        page: Int = 1,
    ): List<Listing> = menu.slots.mapNotNull { slot ->
        if (isNavigationSlot(slot, spec)) return@mapNotNull null
        val id = "${source.name.lowercase(Locale.ROOT)}-p$page-s${slot.index}-${slot.item.item.id}"
        PriceParser.toListing(slot.item, id = id, source = source, category = category)
    }

    /**
     * Parses every active buy-order slot currently shown in [menu].
     */
    @JvmStatic
    @JvmOverloads
    public fun readBuyOrders(
        menu: ContainerMenu,
        spec: MenuSpec = MenuSpec(),
        page: Int = 1,
    ): List<BuyOrder> = menu.slots.mapNotNull { slot ->
        if (isNavigationSlot(slot, spec)) return@mapNotNull null
        val id = "order-p$page-s${slot.index}-${slot.item.item.id}"
        PriceParser.toBuyOrder(slot.item, id = id)
    }

    /**
     * Parses every sell-quote slot currently shown in [menu].
     */
    @JvmStatic
    @JvmOverloads
    public fun readShopQuotes(
        menu: ContainerMenu,
        category: String = "default",
        spec: MenuSpec = MenuSpec(),
    ): List<SellQuote> = menu.slots.mapNotNull { slot ->
        if (isNavigationSlot(slot, spec)) return@mapNotNull null
        PriceParser.toSellQuote(slot.item, category = category)
    }

    /**
     * Whether [slot] holds an expired or claimable auction return based on its hover name or lore cues.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    public fun isExpiredSlot(slot: Slot): Boolean {
        if (slot.isPlayerInventory || slot.item.isEmpty) return false
        val name = slot.item.hoverName?.let(PriceParser::stripFormatting)?.lowercase(Locale.ROOT).orEmpty()
        if (EXPIRED_CUES.any { it in name }) return true
        return slot.item.lore.any { line ->
            val lower = PriceParser.stripFormatting(line).lowercase(Locale.ROOT)
            EXPIRED_CUES.any { it in lower }
        }
    }

    /**
     * Lists every non-navigation slot in [menu] carrying an expired or claimable auction item.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public fun readExpiredSlots(
        menu: ContainerMenu,
        spec: MenuSpec = MenuSpec(),
    ): List<Slot> = menu.slots.filter { slot ->
        !isNavigationSlot(slot, spec) && isExpiredSlot(slot)
    }
}

/**
 * Opens a paged shop or auction chest menu via [openCommand], clicks an optional [category] tab, scans every
 * non-navigation slot across pages up to [MenuSpec.maxPages] (stopping on repeated page fingerprints), and parses
 * [Listing] entries from item tooltips.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.scanListings(
    openCommand: Runnable,
    source: ListingSource = ListingSource.AUCTION,
    category: MenuButton? = null,
    categoryName: String? = null,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): ScanResult<Listing> = scanMenuPages(openCommand, category, spec, abort) { menu, page ->
    MenuScanner.readListings(menu, source = source, category = categoryName, spec = spec, page = page)
}

/**
 * Java-callable [scanListings] launched on [scope].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.scanListings(
    openCommand: Runnable,
    scope: TickScope,
    source: ListingSource = ListingSource.AUCTION,
    category: MenuButton? = null,
    categoryName: String? = null,
    spec: MenuSpec = MenuSpec(),
    done: Consumer<ScanResult<Listing>>? = null,
): Job = scope.launch {
    done?.accept(
        scanListings(
            openCommand = openCommand,
            source = source,
            category = category,
            categoryName = categoryName,
            spec = spec,
        ),
    )
}

/**
 * Opens a paged player buy-order book via [openCommand], scans pages up to [MenuSpec.maxPages] with fingerprint loop
 * termination, and parses active [BuyOrder] entries from item tooltips.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.scanBuyOrders(
    openCommand: Runnable,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): ScanResult<BuyOrder> = scanMenuPages(openCommand, category = null, spec = spec, abort = abort) { menu, page ->
    MenuScanner.readBuyOrders(menu, spec = spec, page = page)
}

/**
 * Java-callable [scanBuyOrders] launched on [scope].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.scanBuyOrders(
    openCommand: Runnable,
    scope: TickScope,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
    done: Consumer<ScanResult<BuyOrder>>? = null,
): Job = scope.launch { done?.accept(scanBuyOrders(openCommand, spec, abort)) }

/**
 * Opens a paged shop or price-guide menu via [openCommand], clicks an optional [category] tab, scans pages up to
 * [MenuSpec.maxPages], and parses [SellQuote] entries in [categoryName] from item tooltips.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.scanShopQuotes(
    openCommand: Runnable,
    category: MenuButton? = null,
    categoryName: String = "default",
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): ScanResult<SellQuote> = scanMenuPages(openCommand, category, spec, abort) { menu, _ ->
    MenuScanner.readShopQuotes(menu, category = categoryName, spec = spec)
}

/**
 * Java-callable [scanShopQuotes] launched on [scope].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.scanShopQuotes(
    openCommand: Runnable,
    scope: TickScope,
    category: MenuButton? = null,
    categoryName: String = "default",
    spec: MenuSpec = MenuSpec(),
    done: Consumer<ScanResult<SellQuote>>? = null,
): Job = scope.launch {
    done?.accept(
        scanShopQuotes(
            openCommand = openCommand,
            category = category,
            categoryName = categoryName,
            spec = spec,
        ),
    )
}

private suspend fun <T> Agent.scanMenuPages(
    openCommand: Runnable,
    category: MenuButton?,
    spec: MenuSpec,
    abort: BooleanSupplier,
    reader: (ContainerMenu, Int) -> List<T>,
): ScanResult<T> {
    if (abort.asBoolean || !body.player.isAlive) return ScanResult(emptyList(), 0, completed = false)
    standStill()
    openCommand.run()
    return withMenuCleanup {
        val firstMenu = openInitialScanMenu(category, spec, abort)
            ?: return@withMenuCleanup ScanResult(emptyList(), 0, completed = false)
        collectPagedEntries(firstMenu, spec, abort, reader)
    }
}

private suspend fun Agent.openInitialScanMenu(
    category: MenuButton?,
    spec: MenuSpec,
    abort: BooleanSupplier,
): ContainerMenu? {
    var menu = waitPopulatedMenu(spec, abort) ?: return null
    if (category != null) {
        val categorySlot = findButton(menu, category) ?: return null
        val before = slotFingerprint(menu)
        body.clickContainer(categorySlot.index, 0, ContainerInput.PICKUP)
        waitMenuRefresh(menu, before, spec.pageDelayTicks, abort)
        menu = waitPopulatedMenu(spec, abort) ?: return null
    }
    return menu
}

private suspend fun <T> Agent.collectPagedEntries(
    firstMenu: ContainerMenu,
    spec: MenuSpec,
    abort: BooleanSupplier,
    reader: (ContainerMenu, Int) -> List<T>,
): ScanResult<T> {
    val entries = ArrayList<T>()
    val seen = HashSet<Int>()
    var menu: ContainerMenu? = firstMenu
    var pages = 0
    while (menu != null && pages < spec.maxPages && !abort.asBoolean && body.player.isAlive) {
        val fingerprint = slotFingerprint(menu)
        if (!seen.add(fingerprint)) break
        pages++
        entries += reader(menu, pages)
        if (pages >= spec.maxPages) break
        menu = advanceScanPage(menu, fingerprint, spec, abort)
    }
    val completed = !abort.asBoolean && body.player.isAlive
    return ScanResult(entries, pages, completed = completed)
}

private suspend fun Agent.advanceScanPage(
    menu: ContainerMenu,
    before: Int,
    spec: MenuSpec,
    abort: BooleanSupplier,
): ContainerMenu? {
    val nextSlot = findButton(menu, spec.nextPage) ?: return null
    body.clickContainer(nextSlot.index, 0, ContainerInput.PICKUP)
    val refreshed = waitMenuRefresh(menu, before, spec.pageDelayTicks * 3, abort)
    return if (refreshed) body.containerMenu else null
}
