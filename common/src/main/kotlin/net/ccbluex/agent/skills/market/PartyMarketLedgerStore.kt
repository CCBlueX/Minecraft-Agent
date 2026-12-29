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

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.ccbluex.agent.ExperimentalAgentApi
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Immutable persistence record of a shared [PartyMarketLedger]: member roster, rolling fair-value baselines and
 * cumulative party collision counters.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PartyMarketLedgerSnapshot @JvmOverloads constructor(
    public val members: Set<String> = emptySet(),
    public val fairValues: List<FairValueSnapshot> = emptyList(),
    public val duplicateBidsPrevented: Int = 0,
    public val sharedBlacklists: Int = 0,
    public val savedAtTicks: Long = 0L,
    public val version: Int = CURRENT_VERSION,
) {
    public companion object {
        public const val CURRENT_VERSION: Int = 1
    }
}

/**
 * Crash-resilient disk store for [PartyMarketLedgerSnapshot] with atomic `.tmp` writes, `.bak` rotation and automatic
 * corruption recovery: persists shared party fair-value baselines and roster across server restarts and self-heals
 * the primary JSON file from [backupFile] if truncated or corrupted.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class PartyMarketLedgerStore @JvmOverloads constructor(
    public val file: File,
    public val backupFile: File = File(file.absoluteFile.parentFile, "${file.name}.bak"),
) {

    /**
     * Number of ledger snapshots persisted through this store.
     */
    public var saveCount: Int = 0
        private set

    /**
     * Number of times [load] recovered from [backupFile] after [file] was missing or corrupted.
     */
    public var backupRecoveries: Int = 0
        private set

    /**
     * Rotates the previous valid snapshot into [backupFile] and atomically persists [snapshot] to [file].
     */
    public fun save(snapshot: PartyMarketLedgerSnapshot): Boolean = runCatching {
        val existing = loadFile(file)
        if (existing != null) writeAtomic(backupFile, encode(existing))
        writeAtomic(file, encode(snapshot))
        saveCount++
        true
    }.getOrDefault(false)

    /**
     * Loads the latest valid [PartyMarketLedgerSnapshot] from [file], falling back to [backupFile] and self-healing
     * [file] if the primary JSON is missing, truncated or corrupt.
     */
    public fun load(): PartyMarketLedgerSnapshot? {
        loadFile(file)?.let { return it }
        val recovered = loadFile(backupFile) ?: return null
        backupRecoveries++
        runCatching { writeAtomic(file, encode(recovered)) }
        return recovered
    }

    /**
     * Captures [ledger]'s current state and persists it atomically with `.bak` rotation.
     */
    @JvmOverloads
    public fun saveFrom(ledger: PartyMarketLedger, savedAtTicks: Long = 0L): Boolean =
        save(ledger.snapshot(savedAtTicks))

    /**
     * Loads the latest valid snapshot (using `.bak` fallback if needed) and restores it into [ledger].
     */
    public fun restoreInto(ledger: PartyMarketLedger): Boolean {
        val loaded = load() ?: return false
        ledger.restore(loaded)
        return true
    }

    public companion object {

        public const val CURRENT_SCHEMA_VERSION: Int = PartyMarketLedgerSnapshot.CURRENT_VERSION
        public const val MIN_SCHEMA_VERSION: Int = 1

        private val gson: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

        /**
         * Serializes [snapshot] into a versioned JSON payload.
         */
        @JvmStatic
        public fun encode(snapshot: PartyMarketLedgerSnapshot): String = gson.toJson(toDto(snapshot))

        /**
         * Decodes a versioned JSON [json] payload into a [PartyMarketLedgerSnapshot], or null on corrupt input or
         * unsupported schema version.
         */
        @JvmStatic
        public fun decode(json: String): PartyMarketLedgerSnapshot? {
            if (json.isBlank()) return null
            val root = runCatching { gson.fromJson(json, JsonElement::class.java) }.getOrNull() as? JsonObject
                ?: return null
            val ver = readVersion(root) ?: return null
            if (ver !in MIN_SCHEMA_VERSION..CURRENT_SCHEMA_VERSION) return null
            val dto = runCatching { gson.fromJson(root, LedgerSnapshotDto::class.java) }.getOrNull() ?: return null
            return fromDto(dto, ver)
        }

        private fun loadFile(target: File): PartyMarketLedgerSnapshot? {
            if (!target.isFile) return null
            val text = runCatching { target.readText() }.getOrNull() ?: return null
            return decode(text)
        }

        private fun writeAtomic(target: File, payload: String) {
            val parent = target.absoluteFile.parentFile
            parent?.mkdirs()
            val temp = File(parent, "${target.name}.tmp")
            try {
                temp.writeText(payload)
                try {
                    Files.move(
                        temp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (error: Throwable) {
                temp.delete()
                throw error
            }
        }

        private fun readVersion(root: JsonObject): Int? {
            val elem = root.get("schemaVersion") ?: root.get("version") ?: return null
            if (!elem.isJsonPrimitive || !elem.asJsonPrimitive.isNumber) return null
            return runCatching { elem.asInt }.getOrNull()
        }

        private fun toDto(s: PartyMarketLedgerSnapshot): LedgerSnapshotDto = LedgerSnapshotDto(
            schemaVersion = s.version.coerceIn(MIN_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION),
            savedAtTicks = s.savedAtTicks,
            members = s.members.toList(),
            duplicateBidsPrevented = s.duplicateBidsPrevented,
            sharedBlacklists = s.sharedBlacklists,
            fairValues = s.fairValues.map { fv ->
                LedgerFairValueDto(
                    itemId = fv.itemId,
                    ewma = fv.ewma,
                    ewmaUpdatedTick = fv.ewmaUpdatedTick,
                    samples = fv.samples.map {
                        LedgerSampleDto(it.listingId, it.unitPrice, it.seller, it.observedAtTick)
                    },
                )
            },
        )

        private fun fromDto(dto: LedgerSnapshotDto, version: Int): PartyMarketLedgerSnapshot {
            val fairValues = dto.fairValues.orEmpty().mapNotNull { entry ->
                val itemId = entry?.itemId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val samples = entry.samples.orEmpty().mapNotNull { sample ->
                    val price = sample?.unitPrice?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
                    FairValueSample(
                        listingId = sample.listingId.orEmpty(),
                        unitPrice = price,
                        seller = sample.seller.orEmpty(),
                        observedAtTick = (sample.observedAtTick ?: 0L).coerceAtLeast(0L),
                    )
                }
                if (samples.isEmpty()) return@mapNotNull null
                val ewma = entry.ewma?.takeIf { it.isFinite() } ?: 0.0
                FairValueSnapshot(itemId, ewma, samples, (entry.ewmaUpdatedTick ?: 0L).coerceAtLeast(0L))
            }
            return PartyMarketLedgerSnapshot(
                members = dto.members.orEmpty().filterNotNull().filter { it.isNotBlank() }.toSet(),
                fairValues = fairValues,
                duplicateBidsPrevented = (dto.duplicateBidsPrevented ?: 0).coerceAtLeast(0),
                sharedBlacklists = (dto.sharedBlacklists ?: 0).coerceAtLeast(0),
                savedAtTicks = (dto.savedAtTicks ?: 0L).coerceAtLeast(0L),
                version = version,
            )
        }
    }
}

private class LedgerSampleDto(
    val listingId: String? = null,
    val unitPrice: Double? = null,
    val seller: String? = null,
    val observedAtTick: Long? = null,
)

private class LedgerFairValueDto(
    val itemId: String? = null,
    val ewma: Double? = null,
    val ewmaUpdatedTick: Long? = null,
    val samples: List<LedgerSampleDto?>? = null,
)

private class LedgerSnapshotDto(
    val schemaVersion: Int? = null,
    val savedAtTicks: Long? = null,
    val members: List<String?>? = null,
    val duplicateBidsPrevented: Int? = null,
    val sharedBlacklists: Int? = null,
    val fairValues: List<LedgerFairValueDto?>? = null,
)
