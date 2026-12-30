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

/**
 * Operational counters recorded by [Smp] across a session.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class Metrics @JvmOverloads constructor(
    public val teleportsCompleted: Int = 0,
    public val teleportsAborted: Int = 0,
    public val blockedCommandsPrevented: Int = 0,
    public val flipsExecuted: Int = 0,
    public val itemsSold: Int = 0,
    public val itemsBought: Int = 0,
    public val itemsStashed: Int = 0,
)

/**
 * Extended SMP counters for survival, heart-economy and co-op operations.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SurvivalMetrics @JvmOverloads constructor(
    public val baseBuilt: Boolean = false,
    public val heartsWithdrawn: Int = 0,
    public val gravesRecovered: Int = 0,
    public val tpaTrapsDenied: Int = 0,
    public val cropsHarvested: Int = 0,
    public val totemsRestocked: Int = 0,
    public val basesEvacuated: Int = 0,
)

/**
 * Live menu scanning, active auction listing, invalidation, restock and crop-processing counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MarketMetrics @JvmOverloads constructor(
    public val menuScansCompleted: Int = 0,
    public val menuPagesScanned: Int = 0,
    public val auctionsListed: Int = 0,
    public val kelpDried: Int = 0,
    public val listingsInvalidated: Int = 0,
    public val multiplierShifts: Int = 0,
    public val restocksCompleted: Int = 0,
)

/**
 * Modern PvP defense, blast-cover, shield-disable, elytra-disengage, trap-escape, buffing and shulker-evacuation
 * counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class DefenseMetrics @JvmOverloads constructor(
    public val hazardsEvaded: Int = 0,
    public val trapsEscaped: Int = 0,
    public val buffsUsed: Int = 0,
    public val shulkersEvacuated: Int = 0,
    public val blastCoversPlaced: Int = 0,
    public val shieldsDisabled: Int = 0,
    public val elytraEscapes: Int = 0,
)

/**
 * Farm-expansion, chest-overflow, multi-step profit-chain and live event-parsing counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GrowthMetrics @JvmOverloads constructor(
    public val cropsPlanted: Int = 0,
    public val overflowStashed: Int = 0,
    public val chainsExecuted: Int = 0,
    public val eventsParsed: Int = 0,
    public val spawnerMobsKilled: Int = 0,
    public val bulkShulkerItemsPacked: Int = 0,
    public val bulkShulkersUnpacked: Int = 0,
)

/**
 * Active auction-slot lifecycle, repricing, floor reclamation and buy-order counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AuctionMetrics @JvmOverloads constructor(
    public val activeSlots: Int = 0,
    public val realizedProfit: Double = 0.0,
    public val salesCompleted: Int = 0,
    public val auctionsRepriced: Int = 0,
    public val auctionsReclaimed: Int = 0,
    public val ordersPosted: Int = 0,
    public val partialOrdersActive: Int = 0,
    public val ordersClaimed: Int = 0,
)

/**
 * Co-op party TPA security, shared-chest handoff and raid-callout counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PartyMetrics @JvmOverloads constructor(
    public val tpaAccepted: Int = 0,
    public val tpaDenied: Int = 0,
    public val tpaExpired: Int = 0,
    public val sharedDeposited: Int = 0,
    public val sharedPulled: Int = 0,
    public val consumablesStocked: Int = 0,
    public val teamAlertsSent: Int = 0,
    public val duplicateBidsPrevented: Int = 0,
    public val stasisRescues: Int = 0,
)

/**
 * Fair-value `/ah` sniping and spoof-bait rejection counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SnipeMetrics @JvmOverloads constructor(
    public val snipesExecuted: Int = 0,
    public val expectedProfit: Double = 0.0,
    public val baitListingsRejected: Int = 0,
    public val trackedItems: Int = 0,
)

/**
 * Auto-smelter collection, refueling, combat-kit renewal and under-kitted disengagement counters recorded by [Smp].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class RenewalMetrics @JvmOverloads constructor(
    public val smelterItemsCollected: Int = 0,
    public val smeltersRefueled: Int = 0,
    public val kitRestoredFromStorage: Int = 0,
    public val kitItemsBought: Int = 0,
    public val underKittedFlees: Int = 0,
    public val xpBottlesThrown: Int = 0,
    public val chestSwaps: Int = 0,
    public val suppliesCrafted: Int = 0,
    public val potionsBrewed: Int = 0,
    public val kitShulkersUnpacked: Int = 0,
    public val villagerTrades: Int = 0,
    public val booksAcquired: Int = 0,
    public val anvilUpgrades: Int = 0,
    public val bottlesFilled: Int = 0,
    public val smithingUpgrades: Int = 0,
    public val tableEnchants: Int = 0,
    public val booksMerged: Int = 0,
    public val kitShulkersPacked: Int = 0,
    public val depletedVillagersSkipped: Int = 0,
    public val grindstoneDisenchants: Int = 0,
    public val netheriteIngotsCrafted: Int = 0,
    public val templatesDuplicated: Int = 0,
)
