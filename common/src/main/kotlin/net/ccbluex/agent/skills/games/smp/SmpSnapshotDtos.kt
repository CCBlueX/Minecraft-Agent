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

/**
 * Internal Gson wire DTOs for versioned [SmpSnapshotCodec] JSON persistence.
 *
 * @agent gemini-4-neon
 */
internal class BlockPosDto(val x: Int? = null, val y: Int? = null, val z: Int? = null)

/**
 * @agent gemini-4-neon
 */
internal class StashStateDto(
    val home: BlockPosDto? = null,
    val chest: BlockPosDto? = null,
    val isSealed: Boolean? = null,
    val stashedItems: Int? = null,
    val sealPos: BlockPosDto? = null,
    val dimensionId: String? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class StashSnapshotDto(
    val stash: StashStateDto? = null,
    val serverHome: BlockPosDto? = null,
    val landingPos: BlockPosDto? = null,
    val baseBuilt: Boolean? = null,
    val compromisedLocations: List<BlockPosDto?>? = null,
    val dimensionId: String? = null,
    val dimensionStashes: Map<String, StashStateDto?>? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class TrackedAuctionDto(
    val listingId: String? = null,
    val itemId: String? = null,
    val quantity: Int? = null,
    val listPrice: Double? = null,
    val listedAtTick: Long? = null,
    val ttlTicks: Long? = null,
    val status: String? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class PartialOrderDto(
    val orderId: String? = null,
    val itemId: String? = null,
    val unitPrice: Double? = null,
    val totalTarget: Int? = null,
    val delivered: Int? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class BuyOrderProposalDto(
    val inputItemId: String? = null,
    val quantity: Int? = null,
    val bidUnitPrice: Double? = null,
    val outputItemId: String? = null,
    val expectedNetProfit: Double? = null,
    val margin: Double? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class AuctionBookDto(
    val activeListings: List<TrackedAuctionDto?>? = null,
    val orders: List<PartialOrderDto?>? = null,
    val postedOrders: List<BuyOrderProposalDto?>? = null,
    val realizedProfit: Double? = null,
    val totalSales: Int? = null,
    val totalReprices: Int? = null,
    val totalFloorReclaims: Int? = null,
    val totalOrdersClaimed: Int? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class FairValueSampleDto(
    val listingId: String? = null,
    val unitPrice: Double? = null,
    val seller: String? = null,
    val observedAtTick: Long? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class FairValueDto(
    val itemId: String? = null,
    val ewma: Double? = null,
    val ewmaUpdatedTick: Long? = null,
    val samples: List<FairValueSampleDto?>? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class MarketDto(
    val fairValues: List<FairValueDto?>? = null,
    val liveBalance: Double? = null,
    val liveSecondaryBalance: Double? = null,
    val globalMultiplier: Double? = null,
    val categoryMultipliers: Map<String, Double?>? = null,
    val stackedMultipliers: Map<String, Double?>? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class PendingTpaDto(
    val sender: String? = null,
    val isHere: Boolean? = null,
    val receivedAtTick: Long? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class PartyDto(
    val role: String? = null,
    val trustedTeammates: List<String?>? = null,
    val sharedChest: BlockPosDto? = null,
    val pendingTpaOffers: List<PendingTpaDto?>? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class FarmYieldDto(
    val kind: String? = null,
    val realizedValue: Double? = null,
    val activeTicks: Long? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class ShulkerEntryDto(
    val label: String? = null,
    val kind: String? = null,
    val location: String? = null,
    val dimensionId: String? = null,
    val pos: BlockPosDto? = null,
    val itemCount: Int? = null,
    val updatedAtTick: Long? = null,
)

/**
 * @agent gemini-4-neon
 */
internal class SnapshotDto(
    val schemaVersion: Int? = null,
    val savedAtTicks: Long? = null,
    val stash: StashSnapshotDto? = null,
    val auctions: AuctionBookDto? = null,
    val market: MarketDto? = null,
    val party: PartyDto? = null,
    val farmYields: List<FarmYieldDto?>? = null,
    val shulkerCatalog: List<ShulkerEntryDto?>? = null,
)
