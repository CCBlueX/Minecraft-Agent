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
import net.ccbluex.agent.skills.market.TICKS_PER_MINUTE
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.EnumMap

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public enum class FarmSource {
    CROPS,
    SMELTER,
    SPAWNER,
    DIMENSION,
}

/**
 * What a source brought in over the ticks the bot spent on it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class FarmYield @JvmOverloads constructor(
    public val value: Double = 0.0,
    public val ticks: Long = 0L,
) {
    public val perMinute: Double get() = if (ticks > 0L) value * TICKS_PER_MINUTE / ticks else 0.0
}

/**
 * Ranks the sources by what they brought in and what the market pays for their goods.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class FarmRanker {

    private val yields = EnumMap<FarmSource, FarmYield>(FarmSource::class.java)

    fun record(source: FarmSource, value: Double, ticks: Long) {
        if (value < 0.0 || ticks <= 0L) return
        val earlier = yields[source] ?: FarmYield()
        yields[source] = FarmYield(earlier.value + value, earlier.ticks + ticks)
    }

    operator fun get(source: FarmSource): FarmYield? = yields[source]

    fun snapshot(): Map<FarmSource, FarmYield> = yields.toMap()

    fun restore(snapshot: Map<FarmSource, FarmYield>) {
        yields.clear()
        snapshot.forEach { (source, yielded) -> record(source, yielded.value, yielded.ticks) }
    }

    /**
     * The best of [available], the first one when they tie.
     */
    fun best(available: Collection<FarmSource>, economy: Economy? = null): FarmSource? =
        available.maxByOrNull { perMinute(it, economy) }

    private fun perMinute(source: FarmSource, economy: Economy?): Double {
        val expected = economy?.let { expected(source, it) } ?: 0.0
        val seen = yields[source]?.perMinute ?: return expected
        return if (expected > 0.0) seen * 0.4 + expected * 0.6 else seen
    }

    private fun expected(source: FarmSource, economy: Economy): Double {
        val goods = GOODS_OF.getValue(source)
        val price = goods.items.maxOf { item ->
            maxOf(
                Trading.directUnitPrice(economy, item),
                Trading.bestOrderFor(economy, item, 64)?.unitPrice ?: 0.0,
            )
        }
        return price * goods.perMinute
    }

    private class Goods(val perMinute: Int, vararg val items: Item)

    private companion object {
        val GOODS_OF = mapOf(
            FarmSource.CROPS to
                Goods(24, Items.BAMBOO, Items.SUGAR_CANE, Items.KELP, Items.CACTUS, Items.WHEAT),
            FarmSource.SMELTER to Goods(16, Items.DRIED_KELP_BLOCK, Items.IRON_INGOT, Items.GOLD_INGOT),
            FarmSource.SPAWNER to Goods(
                28,
                Item.of("bone"), Item.of("gunpowder"), Item.of("rotten_flesh"), Item.of("string"),
                Items.BLAZE_ROD, Items.IRON_INGOT,
            ),
            FarmSource.DIMENSION to
                Goods(20, Item.of("quartz"), Item.of("gold_nugget"), Items.BLAZE_ROD, Items.CHORUS_FRUIT),
        )
    }
}
