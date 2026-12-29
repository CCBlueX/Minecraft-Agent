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
 * A server's virtual economy as the host reads it from scoreboards, chat or menu scans: balances, category sell
 * multipliers, direct sell quotes, player buy orders, shop or auction listings and known processing conversions.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public interface Economy {

    /**
     * Primary currency balance.
     */
    public val balance: Double

    /**
     * Secondary currency balance, such as shards or tokens; 0 when the server has none.
     */
    public val secondaryBalance: Double get() = 0.0

    /**
     * Multiplier applied to direct sales in [category], such as `blocks` or `crops`.
     */
    public fun sellMultiplier(category: String): Double = 1.0

    /**
     * Base direct-sale prices before category multipliers.
     */
    public val sellQuotes: List<SellQuote> get() = emptyList()

    /**
     * Open player buy orders that can be fulfilled for primary currency.
     */
    public val buyOrders: List<BuyOrder> get() = emptyList()

    /**
     * Items currently offered for purchase in server shops or player auctions.
     */
    public val listings: List<Listing> get() = emptyList()

    /**
     * Crafting or smelting conversions between raw commodities and processed goods.
     */
    public val conversions: List<Conversion> get() = emptyList()
}

/**
 * One base direct-sale price in [category], scaled by [Economy.sellMultiplier].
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
 * One open player buy order paying [unitPrice] per item for up to [remaining] items.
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
 * Where a purchasable [Listing] comes from.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ListingSource {
    SHOP,
    AUCTION,
}

/**
 * One item stack offered for purchase at [price].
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
)

/**
 * One crafting or smelting conversion turning [inputCount] of [input] into [outputCount] of [output] at an extra
 * [processingCost] (fuel, bone meal or station overhead) per batch.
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
 * Which sale channel liquidates items.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class SaleChannel {
    DIRECT_SELL,
    BUY_ORDER,
    AUCTION_HOUSE,
}

/**
 * A concrete market action picked by [Trading].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface TradePlan {

    /**
     * Deliver [quantity] items into [order], beating direct sale by [marginOverDirect].
     *
     * @agent gemini-4-neon
     */
    public data class FulfillOrder(
        public val order: BuyOrder,
        public val quantity: Int,
        public val expectedRevenue: Double,
        public val marginOverDirect: Double,
    ) : TradePlan

    /**
     * Liquidate [quantity] of [item] directly through the server's sell command or sell chest.
     *
     * @agent gemini-4-neon
     */
    public data class DirectSell(
        public val item: Item,
        public val quantity: Int,
        public val unitPrice: Double,
        public val expectedRevenue: Double,
    ) : TradePlan

    /**
     * Convert [batches] of [conversion] before selling through [channel], when net profit exceeds [rawAlternative].
     *
     * @agent gemini-4-neon
     */
    public data class ProcessAndSell @JvmOverloads constructor(
        public val conversion: Conversion,
        public val batches: Int,
        public val channel: SaleChannel,
        public val expectedNetProfit: Double,
        public val rawAlternative: Double,
        public val order: BuyOrder? = null,
    ) : TradePlan

    /**
     * Buy [listing] and deliver [quantity] into [order] for an immediate arbitrage [expectedProfit].
     *
     * @agent gemini-4-neon
     */
    public data class Flip(
        public val listing: Listing,
        public val order: BuyOrder,
        public val quantity: Int,
        public val expectedProfit: Double,
    ) : TradePlan

    /**
     * Buy [listing] from the shop or auction house for [reason].
     *
     * @agent gemini-4-neon
     */
    public data class Buy(
        public val listing: Listing,
        public val reason: String,
    ) : TradePlan

    /**
     * List [quantity] of [item] on the auction house at [listPrice], undercutting [marketUnitPrice] after [taxRate]
     * when expected net revenue [expectedNetRevenue] significantly beats [directAlternative].
     *
     * @agent gemini-4-neon
     */
    public data class ListAuction(
        public val item: Item,
        public val quantity: Int,
        public val listPrice: Double,
        public val expectedNetRevenue: Double,
        public val directAlternative: Double,
        public val marketUnitPrice: Double,
        public val taxRate: Double,
    ) : TradePlan
}
