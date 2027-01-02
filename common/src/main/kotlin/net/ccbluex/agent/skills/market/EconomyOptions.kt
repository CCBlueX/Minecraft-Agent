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

/**
 * When a bot trades and how: what it keeps, what a deal has to earn, and the menus of the server's market.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class EconomyOptions @JvmOverloads constructor(
    public val reserveBalance: Double = 500.0,
    public val minMargin: Double = 0.15,
    public val minProfit: Double = 50.0,
    public val sellMenu: MenuSpec = MenuSpec(confirm = null),
    public val shopMenu: MenuSpec = MenuSpec(),
    public val orderMenu: MenuSpec = MenuSpec(),
    public val scanIntervalTicks: Int = 600,
    public val auctionSlots: Int = 5,
    public val auctionTaxRate: Double = 0.05,
    public val auctionUndercutRatio: Double = 0.05,
    public val minAuctionPremium: Double = 0.25,
    public val minAuctionPrice: Double = 100.0,
    public val auctionCooldownTicks: Int = 40,
    public val listingTtlTicks: Long = 12_000L,
    public val maxPostedOrders: Int = 2,
    public val minOrderMargin: Double = 0.25,
    public val auctionsButton: MenuButton = MenuButton.ByName("My Auctions"),
    public val expiredButton: MenuButton = MenuButton.ByName("Expired"),
    public val claimButton: MenuButton = MenuButton.ByName("Claim"),
    public val exposure: ExposureLimits = ExposureLimits(),
    public val fairValue: FairValueOptions = FairValueOptions(),
) {
    internal fun spendable(economy: Economy): Double = (economy.balance - reserveBalance).coerceAtLeast(0.0)

    internal fun undercut(price: Double): Double =
        kotlin.math.floor(minOf(price * (1.0 - auctionUndercutRatio), price - 1.0)).coerceAtLeast(1.0)
}

/**
 * How much of its money a bot puts into one item and into the market as a whole.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ExposureLimits @JvmOverloads constructor(
    public val maxItemRatio: Double = 0.35,
    public val maxTotalRatio: Double = 0.75,
    public val minVelocity: Double = 0.15,
) {
    /**
     * @agent claude-opus-5-6
     */
    public fun budgetFor(item: Item, cash: Double, reserve: Double, committed: Map<Item, Double>): Double {
        val inMarket = committed.values.sum()
        val equity = cash + inMarket
        return minOf(
            cash - reserve,
            equity * maxItemRatio - (committed[item] ?: 0.0),
            equity * maxTotalRatio - inMarket,
        ).coerceAtLeast(0.0)
    }

    public companion object {
        @JvmField
        public val UNLIMITED: ExposureLimits = ExposureLimits(1.0, 1.0, 0.0)
    }
}
