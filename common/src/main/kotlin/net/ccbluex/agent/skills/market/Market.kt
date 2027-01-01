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
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack

/**
 * What a server's market offers right now.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public interface Economy {
    public val balance: Double

    public val secondaryBalance: Double get() = 0.0

    public fun sellMultiplier(category: String): Double = 1.0

    public val sellQuotes: List<SellQuote> get() = emptyList()

    public val buyOrders: List<BuyOrder> get() = emptyList()

    public val listings: List<Listing> get() = emptyList()

    public val conversions: List<Conversion> get() = emptyList()
}

/**
 * What the server itself pays for one item, before its category's multiplier.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SellQuote @JvmOverloads constructor(
    public val item: Item,
    public val unitPrice: Double,
    public val category: String = "default",
)

/**
 * A player's standing offer to buy an item.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BuyOrder @JvmOverloads constructor(
    public val id: String,
    public val item: Item,
    public val unitPrice: Double,
    public val remaining: Int,
    public val buyer: String = "",
)

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ListingSource {
    SHOP,
    AUCTION,
}

/**
 * A stack for sale; [price] is for all of it.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Listing @JvmOverloads constructor(
    public val id: String,
    public val stack: ItemStack,
    public val price: Double,
    public val source: ListingSource = ListingSource.SHOP,
    public val category: String? = null,
    public val secondaryCurrency: Boolean = false,
    public val seller: String = "",
) {
    public val unitPrice: Double get() = price / stack.count.coerceAtLeast(1)

    public val isBuyable: Boolean get() = !secondaryCurrency && !stack.isEmpty && price > 0.0

    internal fun isBy(name: String): Boolean = name.isNotEmpty() && seller.equals(name, ignoreCase = true)
}

/**
 * Turning one item into another, by crafting or smelting.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Conversion @JvmOverloads constructor(
    public val input: Item,
    public val inputCount: Int,
    public val output: Item,
    public val outputCount: Int = 1,
    public val processingCost: Double = 0.0,
)

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class SaleChannel {
    DIRECT_SELL,
    BUY_ORDER,
    AUCTION_HOUSE,
}

/**
 * @agent claude-opus-5-6
 */
internal fun Economy.cheapestAuction(item: Item, owner: String = ""): Listing? = listings
    .filter { it.source == ListingSource.AUCTION && it.isBuyable && it.stack.item == item && !it.isBy(owner) }
    .minByOrNull { it.unitPrice }
