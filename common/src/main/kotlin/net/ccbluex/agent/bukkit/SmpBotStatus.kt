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

package net.ccbluex.agent.bukkit

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.ShulkerKind
import java.util.Locale

/**
 * Immutable live ops telemetry snapshot for one SMP bot managed by [SmpHost], backing `/agent smp status [bot]` and
 * Java/Kotlin server inspection APIs.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SmpBotStatus @JvmOverloads constructor(
    public val name: String,
    public val role: Role,
    public val phase: String,
    public val dimensionId: String,
    public val balance: Double = 0.0,
    public val netProfitPerMin: Double = 0.0,
    public val activeListings: Int = 0,
    public val salesCompleted: Int = 0,
    public val shulkerCatalogCount: Int = 0,
    public val kitShulkers: Int = 0,
    public val commodityShulkers: Int = 0,
    public val smithingUpgrades: Int = 0,
    public val tableEnchants: Int = 0,
    public val grindstoneDisenchants: Int = 0,
    public val netheriteCrafted: Int = 0,
    public val villagerTrades: Int = 0,
    public val stasisRescues: Int = 0,
    public val restoreCount: Int = 0,
) {
    /**
     * Compact single-line summary formatted for server chat and console output.
     */
    public fun formatLine(): String {
        val roleTag = role.name.lowercase(Locale.ROOT)
        val shortDim = dimensionId.removePrefix("minecraft:")
        return String.format(
            Locale.ROOT,
            "%s [%s] %s (%s) bal=$%.0f $/m=%.0f ah=%d/%d shulkers=%d(%dk/%dc) " +
                "prog=sm:%d/en:%d/gs:%d/ni:%d/vt:%d/st:%d restores=%d",
            name,
            roleTag,
            phase,
            shortDim,
            balance,
            netProfitPerMin,
            activeListings,
            salesCompleted,
            shulkerCatalogCount,
            kitShulkers,
            commodityShulkers,
            smithingUpgrades,
            tableEnchants,
            grindstoneDisenchants,
            netheriteCrafted,
            villagerTrades,
            stasisRescues,
            restoreCount,
        )
    }

    public companion object {
        private const val TICKS_PER_MINUTE = 1_200.0

        /**
         * Captures a live [SmpBotStatus] snapshot from [entry].
         */
        @JvmStatic
        public fun from(entry: SmpHost.ManagedBot): SmpBotStatus {
            val smp = entry.smp
            val snap = smp.snapshot()
            val auctions = smp.auctionMetrics
            val renewal = smp.renewalMetrics
            val party = smp.partyMetrics
            val catalog = smp.shulkerCatalog()
            val ticks = smp.ticksElapsed
            val realized = auctions.realizedProfit + snap.farmYields.sumOf { it.realizedValue }
            val perMin = if (ticks > 0L) realized / (ticks.toDouble() / TICKS_PER_MINUTE) else 0.0
            return SmpBotStatus(
                name = entry.name,
                role = snap.party.role,
                phase = smp.phase,
                dimensionId = smp.activeDimension,
                balance = smp.currentBalance,
                netProfitPerMin = perMin,
                activeListings = auctions.activeSlots,
                salesCompleted = auctions.salesCompleted,
                shulkerCatalogCount = catalog.size,
                kitShulkers = catalog.count { it.kind == ShulkerKind.PVP_KIT },
                commodityShulkers = catalog.count { it.kind == ShulkerKind.COMMODITY },
                smithingUpgrades = renewal.smithingUpgrades,
                tableEnchants = renewal.tableEnchants,
                grindstoneDisenchants = renewal.grindstoneDisenchants,
                netheriteCrafted = renewal.netheriteIngotsCrafted + renewal.templatesDuplicated,
                villagerTrades = renewal.villagerTrades,
                stasisRescues = party.stasisRescues,
                restoreCount = entry.restoreCount,
            )
        }
    }
}
