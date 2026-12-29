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
import java.io.File

/**
 * Automatic checkpoint triggers controlling when [Smp] persists its live state into an attached [SmpSnapshotStore].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SnapshotCheckpointOptions @JvmOverloads constructor(
    public val intervalTicks: Int = 600,
    public val saveOnEvacuation: Boolean = true,
    public val saveOnSale: Boolean = true,
    public val saveOnDimensionChange: Boolean = true,
)

/**
 * Crash-resilient disk store for [SmpSnapshot] with `.bak` rotation and automatic corruption fallback: before
 * replacing [file], a valid existing snapshot is rotated atomically into [backupFile]; if [file] is later truncated
 * or corrupted, [load] falls back to [backupFile] and repairs [file] atomically.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class SmpSnapshotStore @JvmOverloads constructor(
    public val file: File,
    public val backupFile: File = File(file.absoluteFile.parentFile, "${file.name}.bak"),
) {

    /**
     * Number of snapshots persisted through this store.
     */
    public var saveCount: Int = 0
        private set

    /**
     * Number of times [load] recovered from [backupFile] after [file] was missing or corrupted.
     */
    public var backupRecoveries: Int = 0
        private set

    /**
     * Session tick recorded on the most recently saved snapshot.
     */
    public var lastSavedTick: Long = -1L
        private set

    /**
     * Rotates the previous valid primary snapshot into [backupFile] and atomically writes [snapshot] to [file];
     * returns true when persisted without error.
     */
    public fun save(snapshot: SmpSnapshot): Boolean = runCatching {
        val existing = SmpSnapshotCodec.load(file)
        if (existing != null) {
            SmpSnapshotCodec.save(backupFile, existing)
        }
        SmpSnapshotCodec.save(file, snapshot)
        saveCount++
        lastSavedTick = snapshot.savedAtTicks
        true
    }.getOrDefault(false)

    /**
     * Loads the latest valid [SmpSnapshot] from [file], falling back to [backupFile] and repairing [file] if the
     * primary JSON is missing, truncated or corrupt; returns null only when neither file yields a valid snapshot.
     */
    public fun load(): SmpSnapshot? {
        SmpSnapshotCodec.load(file)?.let { return it }
        val recovered = SmpSnapshotCodec.load(backupFile) ?: return null
        backupRecoveries++
        runCatching { SmpSnapshotCodec.save(file, recovered) }
        return recovered
    }

    /**
     * Captures [smp]'s current [SmpSnapshot] and saves it to disk; returns true when persisted.
     */
    public fun saveFrom(smp: Smp): Boolean = save(smp.snapshot())

    /**
     * Loads the latest valid snapshot from disk (using `.bak` fallback if needed) and restores it into [smp]; returns
     * true when a snapshot was found and applied.
     */
    public fun restoreInto(smp: Smp): Boolean {
        val loaded = load() ?: return false
        smp.restore(loaded)
        return true
    }
}

/**
 * Persists a checkpoint into the attached [SmpSnapshotStore], if configured.
 *
 * @agent gemini-4-neon
 */
internal fun Session.checkpointNow() {
    val store = snapshotStore ?: return
    if (store.save(snapshot())) lastCheckpointTick = ticks
}

/**
 * Triggers a post-sale checkpoint when enabled on [SnapshotCheckpointOptions].
 *
 * @agent gemini-4-neon
 */
internal fun Session.checkpointOnSale() {
    if (checkpointOptions.saveOnSale) checkpointNow()
}

/**
 * Detects dimension switches and periodic intervals to auto-checkpoint into [SmpSnapshotStore].
 *
 * @agent gemini-4-neon
 */
internal fun Session.tickCheckpoints() {
    val dim = currentDimension()
    if (dim != lastDimensionId) {
        lastDimensionId = dim
        if (checkpointOptions.saveOnDimensionChange) checkpointNow()
    }
    val interval = checkpointOptions.intervalTicks
    if (snapshotStore != null && interval > 0 && ticks - lastCheckpointTick >= interval) {
        checkpointNow()
    }
}
