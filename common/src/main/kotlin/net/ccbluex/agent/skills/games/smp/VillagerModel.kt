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
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item

/**
 * Category of villager trade executed by [VillagerHall].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class VillagerTradeKind {
    FARM_TO_EMERALD,
    EMERALD_TO_BOOK,
    EMERALD_TO_GEAR,
}

/**
 * Controls autonomous SMP villager trading hall loops: converting farmed crops/sticks/paper into emeralds and
 * purchasing discounted enchanted books and diamond gear below `/ah` market prices.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillagerOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val range: Double = 16.0,
    public val maxEmeraldCost: Int = 32,
    public val targetEnchantments: Set<Enchantment> = DEFAULT_TARGET_ENCHANTMENTS,
    public val buyDiamondGear: Boolean = true,
    public val maxTradesPerPass: Int = 12,
    public val retryCooldownTicks: Int = 60,
) {
    public companion object {
        @JvmField
        public val DEFAULT_TARGET_ENCHANTMENTS: Set<Enchantment> = setOf(
            Enchantment.of("mending"),
            Enchantment.of("protection"),
            Enchantment.of("unbreaking"),
            Enchantment.of("looting"),
            Enchantment.of("sharpness"),
        )

        @JvmField
        public val DISABLED: VillagerOptions = VillagerOptions(enabled = false)
    }
}

/**
 * Ranked actionable villager trade selected by [VillagerHall.selectBestTrade].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillagerTradeChoice @JvmOverloads constructor(
    public val offerIndex: Int,
    public val kind: VillagerTradeKind,
    public val inputItem: Item,
    public val inputCount: Int,
    public val outputItem: Item,
    public val outputCount: Int,
    public val emeraldCost: Int = 0,
    public val estimatedMarketValue: Double = 0.0,
)

/**
 * Summary of one autonomous [VillagerHall.tradeWithHall] pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillagerHallResult @JvmOverloads constructor(
    public val emeraldsEarned: Int = 0,
    public val booksBought: Int = 0,
    public val gearBought: Int = 0,
    public val tradesExecuted: Int = 0,
    public val estimatedMarketSavings: Double = 0.0,
) {
    /**
     * Whether at least one villager trade completed.
     */
    public val didTrade: Boolean
        get() = tradesExecuted > 0
}
