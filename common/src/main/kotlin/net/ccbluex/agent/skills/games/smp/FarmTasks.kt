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

import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.skills.market.ProfitChains
import net.ccbluex.agent.world.item.Items
import java.util.EnumSet

private val FARMERS = EnumSet.of(Role.GENERAL, Role.FARMER)
internal const val EXPAND_FARM = "ExpandingFarm"

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val farmTasks: List<Task> = listOf(
    farmTask("DimensionHarvest", FarmSource.DIMENSION, 40) { harvestDimension() },
    farmTask("SpawnerGrinding", FarmSource.SPAWNER, 30) { sweepGrinder() },
    farmTask("Farming", FarmSource.CROPS, 20) { harvestCrops() },
    farmTask("ServicingSmelter", FarmSource.SMELTER, 60) { serviceSmelters() },
)

private fun farmTask(name: String, source: FarmSource, restTicks: Int, work: suspend Session.() -> Int): Task =
    task(name, restTicks, FARMERS, canUse = { farming.best() == source }) {
        farming.harvest(source, restTicks, work)
    }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val expandFarm = task(EXPAND_FARM, roles = FARMERS, canUse = { canExpandFarm() }) {
    val planted = expandRows()
    if (planted > 0 && role == Role.FARMER) rest(EXPAND_FARM, 200)
    planted
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val storeOverflow = task(
    "StoringOverflow",
    retryTicks = 100,
    roles = FARMERS,
    canUse = {
        options.farm.overflowToChest && agent.body.player.inventory.freeSlots <= 6 && overflowChest() != null
    },
) {
    val stored = storeProduce()
    bases.stashed(stored)
    stored
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val dryKelp: Task = task(
    "DryingKelp",
    retryTicks = 100,
    roles = EnumSet.of(Role.GENERAL, Role.TRADER),
    canUse = { options.farm.dryKelp && isWorthDrying(carried(Items.KELP)) },
) {
    dryKelp(options.farm.dryBatchSize)
}

private fun Session.isWorthDrying(kelp: Int): Boolean {
    val economy = economy ?: return false
    return kelp >= options.farm.dryBatchSize &&
        ProfitChains.bestChain(economy, Items.KELP, kelp)?.steps.orEmpty().isNotEmpty()
}
