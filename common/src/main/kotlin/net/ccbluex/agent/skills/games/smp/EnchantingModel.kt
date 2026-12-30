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
 * Controls autonomous SMP Enchanting Table lapis bootstrapping for unenchanted diamond/Netherite armor and weapons
 * before villager halls are built.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EnchantingOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val range: Double = 16.0,
    public val minLevel: Int = 1,
    public val preferTopRow: Boolean = true,
    public val retryCooldownTicks: Int = 60,
) {
    public companion object {
        @JvmField
        public val DISABLED: EnchantingOptions = EnchantingOptions(enabled = false)
    }
}

/**
 * Planned enchanting-table action targeting unenchanted gear in [targetSlot] (`0..35` main, `36..39` worn armor)
 * funded by lapis lazuli in [lapisSlot] (`0..35`).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EnchantingPlan(
    public val targetSlot: Int,
    public val lapisSlot: Int,
)

/**
 * Summary of one autonomous [EnchantingLoop.enchantAtTable] execution.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EnchantingResult @JvmOverloads constructor(
    public val itemsEnchanted: Int = 0,
    public val levelsSpent: Int = 0,
    public val lapisSpent: Int = 0,
) {
    /**
     * Whether at least one gear piece gained enchantments at the table.
     */
    public val didEnchant: Boolean
        get() = itemsEnchanted > 0
}
