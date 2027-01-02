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
import net.ccbluex.agent.skills.games.smp.Smp
import java.util.Locale
import net.ccbluex.agent.skills.market.TICKS_PER_MINUTE

/**
 * What one SMP bot is at and what it got done.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class SmpBotStatus(
    public val name: String,
    public val role: Role,
    public val phase: String,
    public val dimension: String,
    public val balance: Double,
    public val profitPerMinute: Double,
    public val auctions: Int,
    public val sales: Int,
    public val kitShulkers: Int,
    public val goodsShulkers: Int,
    public val done: Map<String, Int>,
) {
    override fun toString(): String = String.format(
        Locale.ROOT,
        "%s [%s] %s (%s) bal=$%.0f $/m=%.0f ah=%d/%d shulkers=%dk/%dc %s",
        name,
        role.name.lowercase(Locale.ROOT),
        phase,
        dimension.removePrefix("minecraft:"),
        balance,
        profitPerMinute,
        auctions,
        sales,
        kitShulkers,
        goodsShulkers,
        done.entries.joinToString(" ") { "${it.key}:${it.value}" },
    ).trim()

    internal companion object {
        fun of(name: String, smp: Smp): SmpBotStatus {
            val session = smp.session
            val snapshot = smp.snapshot()
            val profit = snapshot?.let { it.auctions.profit + it.farmYields.values.sumOf { farm -> farm.value } } ?: 0.0
            val shulkers = snapshot?.shulkers.orEmpty()
            return SmpBotStatus(
                name = name,
                role = smp.config.party.role,
                phase = smp.phase,
                dimension = session?.stash?.dimensionId ?: smp.config.stash.dimensionId,
                balance = session?.economy?.balance ?: snapshot?.market?.balance ?: 0.0,
                profitPerMinute = profit * TICKS_PER_MINUTE / (snapshot?.ticks ?: 0L).coerceAtLeast(1L),
                auctions = snapshot?.auctions?.auctions.orEmpty().size,
                sales = snapshot?.auctions?.sales ?: 0,
                kitShulkers = shulkers.count { it.kind == ShulkerKind.PVP_KIT },
                goodsShulkers = shulkers.count { it.kind == ShulkerKind.COMMODITY },
                done = session?.doneTasks.orEmpty(),
            )
        }
    }
}
