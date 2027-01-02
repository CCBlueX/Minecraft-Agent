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
 * Where a packed shulker box is.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ShulkerLocation {
    INVENTORY,
    ENDER_CHEST,
}

/**
 * One box of spare kit, known by its [label].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ShulkerEntry @JvmOverloads constructor(
    public val label: String,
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
internal class ShulkerCatalog {

    private val entries = LinkedHashMap<String, ShulkerEntry>()

    /**
     * Adds [entry], in place of the one with the same label.
     */
    fun record(entry: ShulkerEntry) {
        if (entry.label.isNotBlank()) entries[entry.label] = entry
    }

    fun snapshot(): List<ShulkerEntry> = entries.values.toList()

    fun restore(saved: List<ShulkerEntry>) {
        entries.clear()
        saved.forEach(::record)
    }
}
