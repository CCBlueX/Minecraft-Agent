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

import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.burnTicks
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.craft.smelt
import net.ccbluex.agent.skills.market.ChainPlan
import net.ccbluex.agent.skills.market.ConversionStep
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.ProcessingKind
import net.ccbluex.agent.skills.market.ProfitChains
import net.ccbluex.agent.skills.market.SaleChannel
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

private val SMELT_FUELS: List<Item> = listOf(
    Items.COAL,
    Items.CHARCOAL,
    Items.DRIED_KELP_BLOCK,
    Items.BLAZE_ROD,
    Items.BAMBOO_BLOCK,
    Items.BAMBOO,
    Items.STICK,
)

/**
 * Multi-step crafting and smelting chain selection and execution helpers for [Session].
 *
 * @agent gemini-4-neon
 */
internal fun Session.bestCarriedChain(economy: Economy): ChainPlan? {
    val counts = carriedCommodityCounts()
    val executableSteps = ProfitChains.catalogFor(economy).filter { canExecuteStep(it) }
    if (executableSteps.isEmpty()) return null
    return counts.entries
        .mapNotNull { (item, count) ->
            ProfitChains.bestChain(economy, item, count, steps = executableSteps)
                ?.takeIf { it.steps.isNotEmpty() }
        }
        .maxByOrNull { it.economics.expectedNetProfit }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.executeChainSale(chain: ChainPlan): Int {
    for (step in chain.steps) {
        if (abortCheck().asBoolean) return 0
        val available = agent.body.player.inventory.countItem(step.conversion.input)
        val batches = available / step.conversion.inputCount.coerceAtLeast(1)
        if (batches <= 0) break
        val produced = executeConversionStep(step, batches)
        if (produced <= 0) break
    }
    val outputCount = agent.body.player.inventory.countItem(chain.output)
    if (outputCount <= 0) return 0
    val order = chain.order
    return if (chain.economics.channel == SaleChannel.BUY_ORDER && order != null) {
        deliverOrder(order, outputCount).also { marketCache.markOrderDelivered(order, it) }
    } else {
        directSell(chain.output, outputCount)
    }
}

private suspend fun Session.executeConversionStep(step: ConversionStep, batches: Int): Int {
    val conv = step.conversion
    return when (step.kind) {
        ProcessingKind.SMOKE -> {
            val dried = SmpFarm.dryKelp(agent, batches * conv.inputCount, abortCheck())
            if (dried > 0) kelpDried += dried
            dried
        }
        ProcessingKind.SMELT -> agent.smelt(setOf(conv.input), batches * conv.inputCount, SMELT_FUELS)
        ProcessingKind.CRAFT -> {
            val recipe = GridRecipes.of(conv.output).firstOrNull() ?: return 0
            agent.craft(recipe, batches) * conv.outputCount
        }
    }
}

private fun Session.canExecuteStep(step: ConversionStep): Boolean = when (step.kind) {
    ProcessingKind.CRAFT -> GridRecipes.of(step.conversion.output).isNotEmpty()
    ProcessingKind.SMOKE, ProcessingKind.SMELT -> hasCarryFuel() && hasNearbyStation(step.kind)
}

private fun Session.hasCarryFuel(): Boolean =
    SMELT_FUELS.any { burnTicks(it) > 0 && agent.body.player.inventory.countItem(it) > 0 }

private fun Session.hasNearbyStation(kind: ProcessingKind): Boolean {
    val inv = agent.body.player.inventory
    if (kind == ProcessingKind.SMOKE && inv.countItem(Items.SMOKER) > 0) return true
    if (inv.countItem(Items.FURNACE) > 0) return true
    val center = agent.body.player.blockPosition()
    val level = agent.body.level
    for (dy in -3..3) {
        for (dx in -12..12) {
            for (dz in -12..12) {
                val state = level.getBlockState(center.offset(dx, dy, dz))
                if (state.`is`(Blocks.SMOKER) || state.`is`(Blocks.FURNACE)) return true
            }
        }
    }
    return false
}
