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
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.EnumMap

/**
 * Competing SMP resource-generation activities ranked dynamically by realized and estimated `$/min`.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class FarmSourceKind {
    CROP_FARM,
    SMELTER,
    SPAWNER_GRINDER,
    DIMENSION_LOOP,
}

/**
 * Realized throughput record for one [FarmSourceKind] tracked by [FarmRanker].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FarmYieldReport(
    public val kind: FarmSourceKind,
    public val realizedValue: Double,
    public val activeTicks: Long,
    public val profitPerMinute: Double,
)

/**
 * Summary of one spawner/grinder sweep and shulker bulk-packing pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GrinderSweepResult @JvmOverloads constructor(
    public val mobsKilled: Int = 0,
    public val itemsCollected: Int = 0,
    public val shulkersPacked: Int = 0,
    public val itemsPacked: Int = 0,
) {
    /**
     * Whether any mob kills, hopper collections or shulker bulk packs occurred.
     */
    public val didWork: Boolean
        get() = mobsKilled > 0 || itemsCollected > 0 || itemsPacked > 0
}

/**
 * Tracks realized `$/min` across [FarmSourceKind]s and combines live realized yield with current [Economy] quote
 * estimates so an SMP bot automatically shifts effort to the highest-paying farm source when multipliers shift.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class FarmRanker {

    private class Accumulator(var value: Double = 0.0, var ticks: Long = 0L)

    private val stats = EnumMap<FarmSourceKind, Accumulator>(FarmSourceKind::class.java)

    /**
     * Records [realizedValue] currency generated over [activeTicks] for [kind].
     */
    public fun record(kind: FarmSourceKind, realizedValue: Double, activeTicks: Long) {
        if (realizedValue < 0.0 || activeTicks <= 0L) return
        val acc = stats.computeIfAbsent(kind) { Accumulator() }
        acc.value += realizedValue
        acc.ticks += activeTicks
    }

    /**
     * Realized throughput report for [kind], or null when no samples have been recorded.
     */
    public fun report(kind: FarmSourceKind): FarmYieldReport? {
        val acc = stats[kind] ?: return null
        if (acc.ticks <= 0L) return null
        val perMin = acc.value / (acc.ticks.toDouble() / TICKS_PER_MINUTE)
        return FarmYieldReport(kind, acc.value, acc.ticks, perMin)
    }

    /**
     * Immutable snapshot of all recorded [FarmYieldReport]s for schema v3 persistence.
     */
    public fun snapshot(): List<FarmYieldReport> = FarmSourceKind.entries.mapNotNull(::report)

    /**
     * Restores persisted [reports] into this ranker after a disconnect or server restart.
     */
    public fun restore(reports: Collection<FarmYieldReport>) {
        stats.clear()
        for (entry in reports) {
            if (entry.realizedValue >= 0.0 && entry.activeTicks > 0L) {
                stats[entry.kind] = Accumulator(entry.realizedValue, entry.activeTicks)
            }
        }
    }

    /**
     * Ranks [available] sources descending by expected `$/min`, blending observed yield with live [economy] quote
     * estimates so price shifts re-order priorities immediately even before new samples finish.
     */
    @JvmOverloads
    public fun rank(
        available: Collection<FarmSourceKind>,
        economy: Economy? = null,
    ): List<FarmYieldReport> = available
        .distinct()
        .map { kind ->
            val observed = report(kind)
            val estPerMin = economy?.let { estimatePerMinute(kind, it) } ?: 0.0
            val blended = when {
                observed == null -> estPerMin
                estPerMin > 0.0 -> observed.profitPerMinute * 0.4 + estPerMin * 0.6
                else -> observed.profitPerMinute
            }
            FarmYieldReport(
                kind = kind,
                realizedValue = observed?.realizedValue ?: 0.0,
                activeTicks = observed?.activeTicks ?: 0L,
                profitPerMinute = blended,
            )
        }
        .sortedByDescending { it.profitPerMinute }

    /**
     * Highest-paying source among [available] under current [economy] prices and observed yields.
     */
    @JvmOverloads
    public fun bestAvailable(
        available: Collection<FarmSourceKind>,
        economy: Economy? = null,
    ): FarmSourceKind? = rank(available, economy).firstOrNull()?.kind

    private fun estimatePerMinute(kind: FarmSourceKind, economy: Economy): Double = when (kind) {
        FarmSourceKind.CROP_FARM -> maxUnitOf(economy, CROP_BENCH_ITEMS) * CROP_ITEMS_PER_MIN
        FarmSourceKind.SMELTER -> maxUnitOf(economy, SMELTER_BENCH_ITEMS) * SMELTER_ITEMS_PER_MIN
        FarmSourceKind.SPAWNER_GRINDER -> maxUnitOf(economy, GRINDER_BENCH_ITEMS) * GRINDER_ITEMS_PER_MIN
        FarmSourceKind.DIMENSION_LOOP -> maxUnitOf(economy, DIMENSION_BENCH_ITEMS) * DIMENSION_ITEMS_PER_MIN
    }

    private fun maxUnitOf(economy: Economy, items: List<Item>): Double = items.maxOfOrNull { item ->
        val direct = Trading.directUnitPrice(economy, item)
        val order = Trading.bestOrderFor(economy, item, 64)?.unitPrice ?: 0.0
        maxOf(direct, order)
    } ?: 0.0

    private companion object {
        const val TICKS_PER_MINUTE = 1_200.0
        const val CROP_ITEMS_PER_MIN = 24.0
        const val SMELTER_ITEMS_PER_MIN = 16.0
        const val GRINDER_ITEMS_PER_MIN = 28.0
        const val DIMENSION_ITEMS_PER_MIN = 20.0
        val CROP_BENCH_ITEMS = listOf(Items.BAMBOO, Items.SUGAR_CANE, Items.KELP, Items.CACTUS, Items.WHEAT)
        val SMELTER_BENCH_ITEMS = listOf(Items.DRIED_KELP_BLOCK, Items.IRON_INGOT, Items.GOLD_INGOT)
        val GRINDER_BENCH_ITEMS = listOf(
            Item.of("bone"),
            Item.of("gunpowder"),
            Item.of("rotten_flesh"),
            Item.of("string"),
            Items.BLAZE_ROD,
            Items.IRON_INGOT,
        )
        val DIMENSION_BENCH_ITEMS = listOf(
            Item.of("quartz"),
            Item.of("gold_nugget"),
            Items.BLAZE_ROD,
            Items.CHORUS_FRUIT,
        )
    }
}
