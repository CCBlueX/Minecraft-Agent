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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.Level

/**
 * Functional role of a cataloged shulker box in [ShulkerCatalog].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ShulkerKind {
    PVP_KIT,
    COMMODITY,
    VALUABLES,
}

/**
 * Storage location where a cataloged shulker box currently resides.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ShulkerLocation {
    INVENTORY,
    ENDER_CHEST,
    VAULT_CHEST,
    WORLD_BLOCK,
}

/**
 * Immutable catalog record of one labeled kit, commodity or valuables shulker box persisted in schema v4
 * [SmpSnapshot]s across reconnects and restarts.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ShulkerEntry @JvmOverloads constructor(
    public val label: String,
    public val kind: ShulkerKind,
    public val location: ShulkerLocation,
    public val dimensionId: String = Level.OVERWORLD,
    public val pos: BlockPos? = null,
    public val itemCount: Int = 0,
    public val updatedAtTick: Long = 0L,
)

/**
 * Tracks labeled PvP-kit, commodity and valuables shulker boxes across inventory, `/ec`, vault chests and dimensions
 * so sessions never lose track of backup kits or bulk stock across restarts.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class ShulkerCatalog {

    private val entries = LinkedHashMap<String, ShulkerEntry>()

    /**
     * Number of currently cataloged shulker boxes.
     */
    public val size: Int
        get() = entries.size

    /**
     * Records or updates [entry] keyed by its [ShulkerEntry.label].
     */
    public fun record(entry: ShulkerEntry) {
        if (entry.label.isNotBlank()) entries[entry.label] = entry
    }

    /**
     * Removes the shulker entry named [label]; returns true when an entry was removed.
     */
    public fun remove(label: String): Boolean = entries.remove(label) != null

    /**
     * Returns all cataloged shulker entries matching [kind].
     */
    public fun byKind(kind: ShulkerKind): List<ShulkerEntry> = entries.values.filter { it.kind == kind }

    /**
     * Returns all cataloged backup PvP-kit shulker entries.
     */
    public fun kitShulkers(): List<ShulkerEntry> = byKind(ShulkerKind.PVP_KIT)

    /**
     * Returns all cataloged bulk commodity shulker entries.
     */
    public fun commodityShulkers(): List<ShulkerEntry> = byKind(ShulkerKind.COMMODITY)

    /**
     * Immutable list copy of all cataloged shulker entries for schema v4 [SmpSnapshot] persistence.
     */
    public fun snapshot(): List<ShulkerEntry> = entries.values.toList()

    /**
     * Replaces this catalog with [saved] entries from an [SmpSnapshot].
     */
    public fun restore(saved: List<ShulkerEntry>) {
        entries.clear()
        for (entry in saved) record(entry)
    }
}
