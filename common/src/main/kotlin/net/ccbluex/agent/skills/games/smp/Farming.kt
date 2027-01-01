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

import java.util.EnumMap

/**
 * Which source the bot works next, by what each yields.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Farming(private val session: Session) {

    val ranker = FarmRanker()

    /**
     * When the bot last packed goods into a shulker box, and how often prices had shifted by then.
     */
    var packedAt = -1_000L
    var shiftsWhenPacked = 0

    private val restingUntil = EnumMap<FarmSource, Long>(FarmSource::class.java)
    private var chosenAt = -1L
    private var chosen: FarmSource? = null

    fun best(): FarmSource? {
        if (chosenAt != session.ticks) {
            chosenAt = session.ticks
            chosen = ranker.best(BY_PRIORITY.filter(::isReady), session.economy)
        }
        return chosen
    }

    private fun isReady(source: FarmSource): Boolean =
        session.ticks >= (restingUntil[source] ?: 0L) && when (source) {
            FarmSource.CROPS -> session.hasRipeCrops()
            FarmSource.SMELTER -> session.hasSmelterWork()
            FarmSource.SPAWNER -> session.hasGrinderWork()
            FarmSource.DIMENSION -> session.hasDimensionResources()
        }

    /**
     * Whether the monsters next to the bot are prey, not a danger to walk away from.
     */
    fun isHunting(): Boolean = session.shouldHuntBlazes() || session.shouldHuntAtSpawner()

    /**
     * Does [work] and records what [source] yielded; it then rests [restTicks] when that was nothing.
     */
    suspend fun harvest(source: FarmSource, restTicks: Int, work: suspend Session.() -> Int): Int {
        val started = session.ticks
        val worth = session.trader.carriedGoodsValue()
        val killed = session.count(Stat.MOBS_KILLED)
        val packed = session.count(Stat.SHULKER_ITEMS_PACKED)
        val amount = session.work()
        var gained = (session.trader.carriedGoodsValue() - worth).coerceAtLeast(0.0)
        if (source == FarmSource.SPAWNER) {
            gained += (session.count(Stat.SHULKER_ITEMS_PACKED) - packed) * 10.0
            gained = maxOf(gained, (session.count(Stat.MOBS_KILLED) - killed) * 20.0)
        }
        if (amount > 0 || source != FarmSource.SPAWNER) {
            ranker.record(source, gained, (session.ticks - started).coerceAtLeast(1L))
        }
        if (amount == 0 || source == FarmSource.SMELTER) restingUntil[source] = session.ticks + restTicks
        return amount
    }

    private companion object {
        val BY_PRIORITY = listOf(FarmSource.DIMENSION, FarmSource.SPAWNER, FarmSource.CROPS, FarmSource.SMELTER)
    }
}
