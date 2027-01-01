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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.market.EconomyOptions
import net.ccbluex.agent.skills.market.MenuSpec

/**
 * The kind of server: [LIFESTEAL] guards its hearts, [COOP] follows teammates who ask it to come.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class Mode {
    ECONOMY,
    LIFESTEAL,
    COOP,
}

/**
 * How a bot plays on a survival server. Without a [kit] it fights with whatever it has.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class Options @JvmOverloads constructor(
    public val mode: Mode = Mode.ECONOMY,
    public val teleport: TeleportOptions = TeleportOptions(),
    public val economy: EconomyOptions = EconomyOptions(),
    public val stash: StashOptions = StashOptions(),
    public val lifesteal: LifestealOptions = LifestealOptions(),
    public val grave: GraveOptions = GraveOptions(),
    public val farm: FarmOptions = FarmOptions(),
    public val restock: RestockOptions = RestockOptions(),
    public val kit: KitOptions? = null,
    public val saveIntervalTicks: Int = 600,
)

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class TeleportOptions @JvmOverloads constructor(
    public val warmupTicks: Int = 100,
    public val moveTolerance: Double = 0.25,
    public val arrivalDistance: Double = 24.0,
    public val settleTicks: Int = 15,
    public val maxAttempts: Int = 3,
)

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StashOptions @JvmOverloads constructor(
    public val minBaseOffset: Double = 12.0,
    public val minStashItems: Int = 4,
    public val enderChestMenu: MenuSpec = MenuSpec(confirm = null),
    public val raidDetectRadius: Double = 24.0,
    public val packShulkers: Boolean = true,
)

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class LifestealOptions @JvmOverloads constructor(
    public val criticalHearts: Int = 4,
    public val safeHeartBuffer: Int = 12,
    public val heartItem: ItemMatch? = null,
)

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GraveOptions @JvmOverloads constructor(
    public val maxAgeMillis: Long = 20L * 60 * 60 * 1000,
    public val maxTries: Int = 3,
    public val hostileCheckRange: Double = 16.0,
)

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FarmOptions @JvmOverloads constructor(
    public val range: Double = 16.0,
    public val replantGaps: Boolean = true,
    public val dryKelp: Boolean = true,
    public val dryBatchSize: Int = 8,
    public val expandFarm: Boolean = true,
    public val expandReserve: Int = 8,
    public val overflowToChest: Boolean = true,
)

/**
 * What the bot buys more of when it carries less.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class RestockOptions @JvmOverloads constructor(
    public val minTotems: Int = 2,
    public val minEnderPearls: Int = 4,
    public val minGoldenApples: Int = 4,
    public val minFood: Int = 16,
    public val minFuel: Int = 8,
    public val restockTools: Boolean = true,
) {
    public companion object {
        @JvmField
        public val NONE: RestockOptions = RestockOptions(0, 0, 0, 0, 0, restockTools = false)
    }
}

/**
 * The gear a bot keeps ready for a fight. Below it the bot avoids players and fetches, crafts or buys what is missing.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class KitOptions @JvmOverloads constructor(
    public val minArmorDurabilityRatio: Double = 0.25,
    public val minTotems: Int = 2,
    public val minGoldenApples: Int = 4,
    public val minEnderPearls: Int = 4,
    public val minFireworkRockets: Int = 8,
    public val minObsidian: Int = 8,
    public val minFood: Int = 16,
    public val requireFullArmor: Boolean = true,
    public val avoidPvpWhenUnderKitted: Boolean = true,
    public val maxAuctionOverpayRatio: Double = 1.25,
    public val mendWithXpBottles: Boolean = true,
    public val mendTriggerRatio: Double = 0.60,
    public val mendTargetRatio: Double = 0.90,
)

/**
 * What a bot of a team does.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class Role {
    GENERAL,
    FARMER,
    TRADER,
    WATCHER,
}

/**
 * The team a bot plays in. Only [trustedTeammates] can call it, raise an alarm or make it accept a teleport.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PartyOptions @JvmOverloads constructor(
    public val role: Role = Role.GENERAL,
    public val trustedTeammates: Set<String> = emptySet(),
    public val sharedChest: BlockPos? = null,
    public val tpaExpiryTicks: Long = 600L,
    public val patrolRadius: Double = 10.0,
    public val raidCalloutCooldownTicks: Long = 100L,
    public val sharedTotems: Int = 2,
    public val sharedEnderPearls: Int = 4,
    public val sharedFuel: Int = 16,
) {
    internal fun isTrusted(name: String): Boolean = trustedTeammates.any { it.equals(name, ignoreCase = true) }
}
