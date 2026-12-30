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
import net.ccbluex.agent.world.item.Item

/**
 * Controls autonomous SMP Smithing Table diamond-to-Netherite upgrades.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SmithingOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val range: Double = 16.0,
    public val retryCooldownTicks: Int = 60,
) {
    public companion object {
        @JvmField
        public val DISABLED: SmithingOptions = SmithingOptions(enabled = false)
    }
}

/**
 * Planned Smithing Table upgrade transforming diamond gear in [targetSlot] (`0..35` main, `36..39` worn armor) with
 * template at [templateSlot] and Netherite ingot at [ingotSlot] into [outputItem].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SmithingPlan(
    public val targetSlot: Int,
    public val templateSlot: Int,
    public val ingotSlot: Int,
    public val outputItem: Item,
)

/**
 * Summary of one autonomous [SmithingUpgrade.upgradeAtSmithingTable] execution.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SmithingUpgradeResult @JvmOverloads constructor(
    public val itemsUpgraded: Int = 0,
    public val upgradedItems: List<String> = emptyList(),
) {
    /**
     * Whether at least one diamond piece was upgraded to Netherite.
     */
    public val didUpgrade: Boolean
        get() = itemsUpgraded > 0
}
