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

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.market.AuctionBookSnapshot
import net.ccbluex.agent.skills.market.AuctionStatus
import net.ccbluex.agent.skills.market.BuyOrderProposal
import net.ccbluex.agent.skills.market.FairValueSample
import net.ccbluex.agent.skills.market.FairValueSnapshot
import net.ccbluex.agent.skills.market.PartialOrderProgress
import net.ccbluex.agent.skills.market.TrackedAuction
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Item
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Versioned JSON codec and atomic file persistence for [SmpSnapshot]: serializes multi-dimension [StashSnapshot]
 * coordinates, [AuctionBookSnapshot] active slots and partial buy orders, [MarketSnapshot] fair-value baselines,
 * and [PartySnapshot] rosters across JVM restarts while ignoring unknown fields and rejecting corrupt payloads.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object SmpSnapshotCodec {

    public const val CURRENT_SCHEMA_VERSION: Int = SmpSnapshot.CURRENT_VERSION
    public const val MIN_SCHEMA_VERSION: Int = 1

    private val gson: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    /**
     * Serializes [snapshot] into a versioned JSON string carrying `schemaVersion`.
     */
    @JvmStatic
    public fun encode(snapshot: SmpSnapshot): String = gson.toJson(toDto(snapshot))

    /**
     * Parses a versioned JSON [json] payload into an [SmpSnapshot]; returns null when [json] is blank, malformed,
     * not a JSON object, or declares an unsupported `schemaVersion`. Unknown JSON fields are ignored safely.
     */
    @JvmStatic
    public fun decode(json: String): SmpSnapshot? {
        if (json.isBlank()) return null
        val root = runCatching { gson.fromJson(json, JsonElement::class.java) }.getOrNull() as? JsonObject
            ?: return null
        val schemaVersion = readSchemaVersion(root) ?: return null
        if (schemaVersion !in MIN_SCHEMA_VERSION..CURRENT_SCHEMA_VERSION) return null
        val dto = runCatching { gson.fromJson(root, SnapshotDto::class.java) }.getOrNull() ?: return null
        return fromDto(dto, schemaVersion)
    }

    /**
     * Atomically writes [snapshot] to [file] through a sibling temporary file so readers never observe partial JSON.
     */
    @JvmStatic
    public fun save(file: File, snapshot: SmpSnapshot) {
        val parent = file.absoluteFile.parentFile
        parent?.mkdirs()
        val temp = File(parent, "${file.name}.tmp")
        val payload = encode(snapshot)
        try {
            temp.writeText(payload)
            try {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    /**
     * Loads and decodes an [SmpSnapshot] from [file]; returns null when the file is missing, unreadable, or corrupt.
     */
    @JvmStatic
    public fun load(file: File): SmpSnapshot? {
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return decode(text)
    }

    private fun readSchemaVersion(root: JsonObject): Int? {
        val element: JsonElement = root.get("schemaVersion") ?: root.get("version") ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
        return runCatching { element.asInt }.getOrNull()
    }

    private fun toDto(snapshot: SmpSnapshot): SnapshotDto = SnapshotDto(
        schemaVersion = snapshot.version.coerceIn(MIN_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION),
        savedAtTicks = snapshot.savedAtTicks,
        stash = toStashSnapshotDto(snapshot.stash),
        auctions = toAuctionBookDto(snapshot.auctions),
        market = toMarketDto(snapshot.market),
        party = toPartyDto(snapshot.party),
        farmYields = snapshot.farmYields.map { FarmYieldDto(it.kind.name, it.realizedValue, it.activeTicks) },
        shulkerCatalog = snapshot.shulkerCatalog.map {
            ShulkerEntryDto(
                label = it.label,
                kind = it.kind.name,
                location = it.location.name,
                dimensionId = it.dimensionId,
                pos = it.pos?.let(::toPosDto),
                itemCount = it.itemCount,
                updatedAtTick = it.updatedAtTick,
            )
        },
    )

    private fun toStashSnapshotDto(s: StashSnapshot): StashSnapshotDto = StashSnapshotDto(
        stash = toStashStateDto(s.stash),
        serverHome = s.serverHome?.let(::toPosDto),
        landingPos = s.landingPos?.let(::toPosDto),
        baseBuilt = s.baseBuilt,
        compromisedLocations = s.compromisedLocations.map(::toPosDto),
        dimensionId = s.dimensionId,
        dimensionStashes = s.dimensionStashes.mapValues { (_, state) -> toStashStateDto(state) },
    )

    private fun toStashStateDto(s: StashState): StashStateDto = StashStateDto(
        home = s.home?.let(::toPosDto),
        chest = s.chest?.let(::toPosDto),
        isSealed = s.isSealed,
        stashedItems = s.stashedItems,
        sealPos = s.sealPos?.let(::toPosDto),
        dimensionId = s.dimensionId,
    )

    private fun toAuctionBookDto(a: AuctionBookSnapshot): AuctionBookDto = AuctionBookDto(
        activeListings = a.activeListings.map {
            TrackedAuctionDto(
                listingId = it.listingId,
                itemId = it.item.id,
                quantity = it.quantity,
                listPrice = it.listPrice,
                listedAtTick = it.listedAtTick,
                ttlTicks = it.ttlTicks,
                status = it.status.name,
            )
        },
        orders = a.orders.map {
            PartialOrderDto(it.orderId, it.item.id, it.unitPrice, it.totalTarget, it.delivered)
        },
        postedOrders = a.postedOrders.map {
            BuyOrderProposalDto(
                inputItemId = it.inputItem.id,
                quantity = it.quantity,
                bidUnitPrice = it.bidUnitPrice,
                outputItemId = it.outputItem.id,
                expectedNetProfit = it.expectedNetProfit,
                margin = it.margin,
            )
        },
        realizedProfit = a.realizedProfit,
        totalSales = a.totalSales,
        totalReprices = a.totalReprices,
        totalFloorReclaims = a.totalFloorReclaims,
        totalOrdersClaimed = a.totalOrdersClaimed,
    )

    private fun toMarketDto(m: MarketSnapshot): MarketDto = MarketDto(
        fairValues = m.fairValues.map { fv ->
            FairValueDto(
                itemId = fv.itemId,
                ewma = fv.ewma,
                ewmaUpdatedTick = fv.ewmaUpdatedTick,
                samples = fv.samples.map {
                    FairValueSampleDto(it.listingId, it.unitPrice, it.seller, it.observedAtTick)
                },
            )
        },
        liveBalance = m.liveBalance,
        liveSecondaryBalance = m.liveSecondaryBalance,
        globalMultiplier = m.globalMultiplier,
        categoryMultipliers = m.categoryMultipliers,
        stackedMultipliers = m.stackedMultipliers,
    )

    private fun toPartyDto(p: PartySnapshot): PartyDto = PartyDto(
        role = p.role.name,
        trustedTeammates = p.trustedTeammates.toList(),
        sharedChest = p.sharedChest?.let(::toPosDto),
        pendingTpaOffers = p.pendingTpaOffers.map {
            PendingTpaDto(it.offer.sender, it.offer.isHere, it.receivedAtTick)
        },
    )

    private fun fromDto(dto: SnapshotDto, schemaVersion: Int): SmpSnapshot = SmpSnapshot(
        stash = fromStashSnapshotDto(dto.stash),
        auctions = fromAuctionBookDto(dto.auctions),
        market = fromMarketDto(dto.market),
        party = fromPartyDto(dto.party),
        savedAtTicks = (dto.savedAtTicks ?: 0L).coerceAtLeast(0L),
        version = schemaVersion,
        farmYields = dto.farmYields.orEmpty().mapNotNull(::fromFarmYieldDto),
        shulkerCatalog = dto.shulkerCatalog.orEmpty().mapNotNull(::fromShulkerEntryDto),
    )

    private fun fromShulkerEntryDto(entry: ShulkerEntryDto?): ShulkerEntry? {
        val label = entry?.label?.takeIf { it.isNotBlank() } ?: return null
        val kind = parseEnum(entry.kind, ShulkerKind.COMMODITY)
        val loc = parseEnum(entry.location, ShulkerLocation.INVENTORY)
        val dim = entry.dimensionId?.takeIf { it.isNotBlank() } ?: Level.OVERWORLD
        return ShulkerEntry(
            label = label,
            kind = kind,
            location = loc,
            dimensionId = dim,
            pos = fromPosDto(entry.pos),
            itemCount = (entry.itemCount ?: 0).coerceAtLeast(0),
            updatedAtTick = (entry.updatedAtTick ?: 0L).coerceAtLeast(0L),
        )
    }

    private fun fromFarmYieldDto(entry: FarmYieldDto?): FarmYieldReport? {
        val kind = entry?.kind?.let { runCatching { FarmSourceKind.valueOf(it) }.getOrNull() } ?: return null
        val ticks = entry.activeTicks?.takeIf { it > 0L } ?: return null
        val value = finiteOrZero(entry.realizedValue).coerceAtLeast(0.0)
        return FarmYieldReport(kind, value, ticks, value / (ticks.toDouble() / 1_200.0))
    }

    private fun fromStashSnapshotDto(dto: StashSnapshotDto?): StashSnapshot {
        if (dto == null) return StashSnapshot()
        val fallbackDim = dto.dimensionId?.takeIf { it.isNotBlank() } ?: Level.OVERWORLD
        val primary = fromStashStateDto(dto.stash, fallbackDim)
        val dimMap = LinkedHashMap<String, StashState>()
        dto.dimensionStashes?.forEach { (dim, stateDto) ->
            if (dim.isNotBlank() && stateDto != null) dimMap[dim] = fromStashStateDto(stateDto, dim)
        }
        return StashSnapshot(
            stash = primary,
            serverHome = fromPosDto(dto.serverHome),
            landingPos = fromPosDto(dto.landingPos),
            baseBuilt = dto.baseBuilt ?: false,
            compromisedLocations = dto.compromisedLocations.orEmpty().mapNotNull(::fromPosDto).toSet(),
            dimensionId = primary.dimensionId,
            dimensionStashes = dimMap,
        )
    }

    private fun fromStashStateDto(dto: StashStateDto?, fallbackDimension: String): StashState {
        if (dto == null) return StashState(dimensionId = fallbackDimension)
        val dim = dto.dimensionId?.takeIf { it.isNotBlank() } ?: fallbackDimension
        return StashState(
            home = fromPosDto(dto.home),
            chest = fromPosDto(dto.chest),
            isSealed = dto.isSealed ?: false,
            stashedItems = (dto.stashedItems ?: 0).coerceAtLeast(0),
            sealPos = fromPosDto(dto.sealPos),
            dimensionId = dim,
        )
    }

    private fun fromAuctionBookDto(dto: AuctionBookDto?): AuctionBookSnapshot {
        if (dto == null) return AuctionBookSnapshot()
        return AuctionBookSnapshot(
            activeListings = dto.activeListings.orEmpty().mapNotNull(::fromTrackedAuctionDto),
            orders = dto.orders.orEmpty().mapNotNull(::fromPartialOrderDto),
            postedOrders = dto.postedOrders.orEmpty().mapNotNull(::fromProposalDto),
            realizedProfit = finiteOrZero(dto.realizedProfit),
            totalSales = (dto.totalSales ?: 0).coerceAtLeast(0),
            totalReprices = (dto.totalReprices ?: 0).coerceAtLeast(0),
            totalFloorReclaims = (dto.totalFloorReclaims ?: 0).coerceAtLeast(0),
            totalOrdersClaimed = (dto.totalOrdersClaimed ?: 0).coerceAtLeast(0),
        )
    }

    private fun fromTrackedAuctionDto(entry: TrackedAuctionDto?): TrackedAuction? {
        val id = entry?.listingId?.takeIf { it.isNotBlank() } ?: return null
        val itemId = entry.itemId?.takeIf { it.isNotBlank() } ?: return null
        val qty = entry.quantity?.takeIf { it > 0 } ?: return null
        val price = finitePositive(entry.listPrice) ?: return null
        return TrackedAuction(
            listingId = id,
            item = Item.of(itemId),
            quantity = qty,
            listPrice = price,
            listedAtTick = (entry.listedAtTick ?: 0L).coerceAtLeast(0L),
            ttlTicks = (entry.ttlTicks ?: TrackedAuction.DEFAULT_TTL_TICKS).coerceAtLeast(1L),
            status = parseEnum(entry.status, AuctionStatus.ACTIVE),
        )
    }

    private fun fromPartialOrderDto(entry: PartialOrderDto?): PartialOrderProgress? {
        val id = entry?.orderId?.takeIf { it.isNotBlank() } ?: return null
        val itemId = entry.itemId?.takeIf { it.isNotBlank() } ?: return null
        val price = finitePositive(entry.unitPrice) ?: return null
        val target = (entry.totalTarget ?: 0).coerceAtLeast(0)
        val delivered = (entry.delivered ?: 0).coerceIn(0, target)
        return PartialOrderProgress(id, Item.of(itemId), price, target, delivered)
    }

    private fun fromProposalDto(entry: BuyOrderProposalDto?): BuyOrderProposal? {
        val inputId = entry?.inputItemId?.takeIf { it.isNotBlank() } ?: return null
        val outputId = entry.outputItemId?.takeIf { it.isNotBlank() } ?: return null
        val qty = entry.quantity?.takeIf { it > 0 } ?: return null
        val bid = finitePositive(entry.bidUnitPrice) ?: return null
        return BuyOrderProposal(
            inputItem = Item.of(inputId),
            quantity = qty,
            bidUnitPrice = bid,
            outputItem = Item.of(outputId),
            expectedNetProfit = finiteOrZero(entry.expectedNetProfit),
            margin = finiteOrZero(entry.margin),
        )
    }

    private fun fromMarketDto(dto: MarketDto?): MarketSnapshot {
        if (dto == null) return MarketSnapshot()
        return MarketSnapshot(
            fairValues = dto.fairValues.orEmpty().mapNotNull(::fromFairValueDto),
            liveBalance = dto.liveBalance?.takeIf { it.isFinite() },
            liveSecondaryBalance = dto.liveSecondaryBalance?.takeIf { it.isFinite() },
            globalMultiplier = dto.globalMultiplier?.takeIf { it.isFinite() && it >= 0.0 },
            categoryMultipliers = cleanDoubleMap(dto.categoryMultipliers),
            stackedMultipliers = cleanDoubleMap(dto.stackedMultipliers),
        )
    }

    private fun fromFairValueDto(entry: FairValueDto?): FairValueSnapshot? {
        val itemId = entry?.itemId?.takeIf { it.isNotBlank() } ?: return null
        val samples = entry.samples.orEmpty().mapNotNull(::fromSampleDto)
        if (samples.isEmpty()) return null
        return FairValueSnapshot(
            itemId = itemId,
            ewma = finiteOrZero(entry.ewma),
            samples = samples,
            ewmaUpdatedTick = (entry.ewmaUpdatedTick ?: 0L).coerceAtLeast(0L),
        )
    }

    private fun fromSampleDto(sample: FairValueSampleDto?): FairValueSample? {
        val price = finitePositive(sample?.unitPrice) ?: return null
        return FairValueSample(
            listingId = sample?.listingId.orEmpty(),
            unitPrice = price,
            seller = sample?.seller.orEmpty(),
            observedAtTick = (sample?.observedAtTick ?: 0L).coerceAtLeast(0L),
        )
    }

    private fun fromPartyDto(dto: PartyDto?): PartySnapshot {
        if (dto == null) return PartySnapshot()
        val offers = dto.pendingTpaOffers.orEmpty().mapNotNull { entry ->
            val sender = entry?.sender?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PendingTpa(
                offer = ServerEvent.TpaOffer(sender, entry.isHere ?: false),
                receivedAtTick = (entry.receivedAtTick ?: 0L).coerceAtLeast(0L),
            )
        }
        return PartySnapshot(
            role = parseEnum(dto.role, Role.GENERAL),
            trustedTeammates = dto.trustedTeammates.orEmpty().filterNotNull().filter { it.isNotBlank() }.toSet(),
            sharedChest = fromPosDto(dto.sharedChest),
            pendingTpaOffers = offers,
        )
    }

    private fun toPosDto(pos: BlockPos): BlockPosDto = BlockPosDto(pos.x, pos.y, pos.z)

    private fun fromPosDto(dto: BlockPosDto?): BlockPos? {
        val x = dto?.x ?: return null
        val y = dto.y ?: return null
        val z = dto.z ?: return null
        return BlockPos(x, y, z)
    }

    private fun finitePositive(value: Double?): Double? = value?.takeIf { it.isFinite() && it > 0.0 }

    private fun finiteOrZero(value: Double?): Double = value?.takeIf { it.isFinite() } ?: 0.0

    private fun cleanDoubleMap(raw: Map<String, Double?>?): Map<String, Double> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Double>()
        for ((key, value) in raw) {
            if (key.isNotBlank() && value != null && value.isFinite() && value >= 0.0) out[key] = value
        }
        return out
    }

    private inline fun <reified E : Enum<E>> parseEnum(raw: String?, fallback: E): E =
        raw?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: fallback
}
