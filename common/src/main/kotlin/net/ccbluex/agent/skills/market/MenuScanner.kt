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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.isOffered
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.item.ItemStack
import java.util.Locale
import java.util.function.BooleanSupplier

/**
 * What the pages of a menu offered; not [completed] when the scan was cut short.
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
 * Reads the offers on one page of a menu.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class MenuScanner @JvmOverloads constructor(private val spec: MenuSpec = MenuSpec()) {
    private val buttons = listOfNotNull(spec.nextPage, spec.previousPage, spec.confirm)

    @JvmOverloads
    public fun listings(
        menu: ContainerMenu,
        source: ListingSource = ListingSource.AUCTION,
        category: String? = null,
    ): List<Listing> = offers(menu) { stack ->
        spec.prices.toListing(stack, "", source, category)?.let {
            it.copy(id = "${source.name.lowercase(Locale.ROOT)}-${it.seller}-${it.price}-${stack.count}-${stack.item}")
        }
    }

    public fun buyOrders(menu: ContainerMenu): List<BuyOrder> = offers(menu) { stack ->
        spec.prices.toBuyOrder(stack, "")?.let { it.copy(id = "order-${it.buyer}-${it.unitPrice}-${it.item}") }
    }

    @JvmOverloads
    public fun sellQuotes(menu: ContainerMenu, category: String = "default"): List<SellQuote> =
        offers(menu) { stack -> spec.prices.toSellQuote(stack, category) }

    private fun <T : Any> offers(menu: ContainerMenu, read: (ItemStack) -> T?): List<T> = menu.slots
        .filter { slot -> slot.isOffered && !isPane(slot) && buttons.none { it.matches(slot, spec.prices) } }
        .mapNotNull { read(it.item) }

    private fun isPane(slot: Slot) = slot.item.item.id.endsWith("glass_pane")
}

/**
 * Reads every page of a menu with [read], which gets the page's number.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun <T> Agent.scanMenu(
    openCommand: Runnable,
    spec: MenuSpec = MenuSpec(),
    category: MenuButton? = null,
    abort: BooleanSupplier = BooleanSupplier { false },
    read: (ContainerMenu, Int) -> List<T>,
): ScanResult<T> {
    val entries = ArrayList<T>()
    val seen = HashSet<List<Any?>>()
    val outcome = inMenu(openCommand, spec, abort) {
        openCategory(category, spec, abort)
        for (page in 1..spec.maxPages) {
            val menu = openedMenu(spec, abort)
            if (!seen.add(contentsOf(menu))) break
            entries += read(menu, page)
            val next = findButton(menu, spec.nextPage, spec.prices)?.takeIf { page < spec.maxPages } ?: break
            if (!clickButton(next, spec, abort)) break
        }
        MenuOutcome.Succeeded(seen.size)
    }
    return ScanResult(entries, seen.size, completed = outcome is MenuOutcome.Succeeded)
}
