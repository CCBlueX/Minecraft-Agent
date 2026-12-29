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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.market.ExposureLimits
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuSpec

/**
 * High-level SMP scenario style that drives priorities between economy scaling, heart preservation and co-op play.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class Mode {
    ECONOMY,
    LIFESTEAL,
    COOP,
}

/**
 * Tuning options for [Smp], grouped by subsystem.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Options @JvmOverloads constructor(
    public val mode: Mode = Mode.ECONOMY,
    public val teleport: TeleportOptions = TeleportOptions(),
    public val economy: EconomyOptions = EconomyOptions(),
    public val stash: StashOptions = StashOptions(),
    public val lifesteal: LifestealOptions = LifestealOptions(),
    public val grave: GraveOptions = GraveOptions(),
    public val farm: FarmOptions = FarmOptions(),
)

/**
 * Warmup stillness and arrival settlement settings for server teleports.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class TeleportOptions @JvmOverloads constructor(
    public val warmupTicks: Int = 100,
    public val moveTolerance: Double = 0.25,
    public val arrivalDistance: Double = 24.0,
    public val settleTicks: Int = 15,
    public val maxAttempts: Int = 3,
)

/**
 * Reserve, arbitrage threshold and menu controls for virtual-economy trading.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EconomyOptions @JvmOverloads constructor(
    public val reserveBalance: Double = 500.0,
    public val minFlipMargin: Double = 0.15,
    public val minFlipProfit: Double = 50.0,
    public val sellMenu: MenuSpec = MenuSpec(confirm = null),
    public val shopMenu: MenuSpec = MenuSpec(),
    public val orderMenu: MenuSpec = MenuSpec(),
    public val live: LiveMarketOptions = LiveMarketOptions(),
)

/**
 * Stale-cache live menu scanning, active auction undercutting and slot lifecycle settings.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class LiveMarketOptions @JvmOverloads constructor(
    public val scanIntervalTicks: Int = 600,
    public val auctionTaxRate: Double = 0.05,
    public val auctionUndercutRatio: Double = 0.05,
    public val minAuctionPremium: Double = 0.25,
    public val minAuctionPrice: Double = 100.0,
    public val auctionCooldownTicks: Int = 40,
    public val auction: AuctionOptions = AuctionOptions(),
    public val exposure: ExposureLimits = ExposureLimits(),
)

/**
 * Per-player `/ah` slot cap, expiry/repricing cadence and buy-order creation controls.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AuctionOptions @JvmOverloads constructor(
    public val maxSlots: Int = 5,
    public val listingTtlTicks: Long = 12_000L,
    public val repriceCooldownTicks: Int = 40,
    public val minOrderPostMargin: Double = 0.25,
    public val maxPostedOrders: Int = 2,
    public val manageButton: MenuButton = MenuButton.ByName("My Auctions"),
    public val expiredButton: MenuButton = MenuButton.ByName("Expired"),
    public val claimOrdersButton: MenuButton = MenuButton.ByName("Claim"),
)

/**
 * Concealed underground base, raid-detection, shulker-packing and valuables-stashing settings.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StashOptions @JvmOverloads constructor(
    public val minBaseOffset: Double = 12.0,
    public val baseDepth: Int = 4,
    public val minStashItems: Int = 4,
    public val enderChestMenu: MenuSpec = MenuSpec(confirm = null),
    public val raidDetectRadius: Double = 24.0,
    public val packShulkers: Boolean = true,
)

/**
 * Risk thresholds and heart-banking settings for heart-stealing servers.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class LifestealOptions @JvmOverloads constructor(
    public val criticalHearts: Int = 4,
    public val safeHeartBuffer: Int = 12,
    public val withdrawAmount: Int = 1,
)

/**
 * Expiration and safety limits for death grave recovery.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GraveOptions @JvmOverloads constructor(
    public val maxAgeMillis: Long = 20L * 60 * 60 * 1000,
    public val maxTries: Int = 3,
    public val hostileCheckRange: Double = 16.0,
)

/**
 * Multi-row cash-crop farming, stalk preservation, plot expansion, chest overflow and kelp-drying settings.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FarmOptions @JvmOverloads constructor(
    public val range: Double = 16.0,
    public val replantGaps: Boolean = true,
    public val dryKelp: Boolean = true,
    public val dryBatchSize: Int = 8,
    public val expandFarm: Boolean = true,
    public val expandReserve: Int = 8,
    public val overflowToChest: Boolean = true,
)

/**
 * Autonomous minimum reserve targets for critical SMP consumables, fuel and utility tools.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class RestockOptions @JvmOverloads constructor(
    public val enabled: Boolean = true,
    public val minTotems: Int = 2,
    public val minEnderPearls: Int = 4,
    public val minGoldenApples: Int = 4,
    public val minFood: Int = 16,
    public val minFuel: Int = 8,
    public val restockTools: Boolean = true,
)
