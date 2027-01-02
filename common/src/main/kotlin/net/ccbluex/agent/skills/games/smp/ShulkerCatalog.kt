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
 * What a shulker box in the [ShulkerCatalog] holds.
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
 * Where a shulker box in the [ShulkerCatalog] is.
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
 * One packed shulker box, known by its [label].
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
 * The shulker boxes the bot packed, so that it still knows them after a restart.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class ShulkerCatalog {

    private val entries = LinkedHashMap<String, ShulkerEntry>()

    /**
     * Adds [entry], in place of the one with the same label.
     */
    public fun record(entry: ShulkerEntry) {
        if (entry.label.isNotBlank()) entries[entry.label] = entry
    }

    /**
     * Forgets the shulker box named [label]; false when it was not known.
     */
    public fun remove(label: String): Boolean = entries.remove(label) != null

    public fun kitShulkers(): List<ShulkerEntry> = entries.values.filter { it.kind == ShulkerKind.PVP_KIT }

    public fun commodityShulkers(): List<ShulkerEntry> = entries.values.filter { it.kind == ShulkerKind.COMMODITY }

    public fun snapshot(): List<ShulkerEntry> = entries.values.toList()

    public fun restore(saved: List<ShulkerEntry>) {
        entries.clear()
        saved.forEach(::record)
    }
}
