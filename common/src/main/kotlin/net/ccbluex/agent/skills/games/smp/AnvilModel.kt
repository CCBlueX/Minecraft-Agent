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
 * Type of anvil operation planned by [AnvilUpgrade].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class AnvilActionKind {
    APPLY_BOOK,
    COMBINE_GEAR,
    REPAIR_MATERIAL,
}

/**
 * Controls autonomous SMP anvil enchanting and gear combining/repair loops.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AnvilOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val range: Double = 16.0,
    public val maxLevelCost: Int = 30,
    public val repairDurabilityThreshold: Double = 0.55,
    public val retryCooldownTicks: Int = 60,
) {
    public companion object {
        @JvmField
        public val DISABLED: AnvilOptions = AnvilOptions(enabled = false)
    }
}

/**
 * Planned anvil combine or enchant action targeting player inventory slot [targetSlot] (`0..35` main, `36..39` worn
 * armor) with sacrifice/book slot [sacrificeSlot] (`0..35`).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AnvilPlan @JvmOverloads constructor(
    public val kind: AnvilActionKind,
    public val targetSlot: Int,
    public val sacrificeSlot: Int,
    public val enchantmentId: String? = null,
)

/**
 * Summary of one autonomous [AnvilUpgrade.upgradeAtAnvil] execution.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AnvilUpgradeResult @JvmOverloads constructor(
    public val booksApplied: Int = 0,
    public val itemsRepaired: Int = 0,
    public val levelsSpent: Int = 0,
) {
    /**
     * Whether any enchanted book was applied or gear piece was repaired/combined.
     */
    public val didUpgrade: Boolean
        get() = booksApplied > 0 || itemsRepaired > 0
}
