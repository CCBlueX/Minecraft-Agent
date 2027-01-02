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

package net.ccbluex.agent.skills.market

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ProcessingKind(internal val ticksPerBatch: Int) {
    CRAFT(2),
    SMELT(200),
    SMOKE(100),
}

/**
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ConversionStep @JvmOverloads constructor(
    public val conversion: Conversion,
    public val kind: ProcessingKind = ProcessingKind.CRAFT,
    public val fuelCost: Double = 0.0,
)

/**
 * Selling [consumed] of [input] as [produced] of [output], after [steps]; no steps sell it as it is.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class ChainPlan(
    public val input: Item,
    public val steps: List<ConversionStep>,
    public val output: Item,
    public val consumed: Int,
    public val produced: Int,
    public val sale: Sale,
    public val processingCost: Double,
    public val ticks: Int,
) {
    public val netProfit: Double get() = sale.revenue - processingCost

    public val profitPerMinute: Double get() = netProfit * TICKS_PER_MINUTE / ticks
}

internal const val TICKS_PER_MINUTE = 1_200.0

/**
 * Finds what is worth processing before it is sold.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public object ProfitChains {
    private val RAW_GOLD = Item.of("raw_gold")
    private val QUARTZ = Item.of("quartz")

    private val STANDARD = listOf(
        ConversionStep(Conversion(Items.KELP, 1, Items.DRIED_KELP), ProcessingKind.SMOKE),
        ConversionStep(Conversion(Items.RAW_IRON, 1, Items.IRON_INGOT), ProcessingKind.SMELT),
        ConversionStep(Conversion(RAW_GOLD, 1, Items.GOLD_INGOT), ProcessingKind.SMELT),
    ) + listOf(
        Conversion(Items.DRIED_KELP, 9, Items.DRIED_KELP_BLOCK),
        Conversion(Items.BAMBOO, 9, Items.BAMBOO_BLOCK),
        Conversion(Items.SUGAR_CANE, 3, Items.PAPER, 3),
        Conversion(Items.WHEAT, 9, Items.HAY_BLOCK),
        Conversion(Items.WHEAT, 3, Items.BREAD),
        Conversion(Items.HAY_BLOCK, 1, Items.WHEAT, 9),
        Conversion(Items.IRON_INGOT, 9, Item.of("iron_block")),
        Conversion(Items.GOLD_INGOT, 9, Item.of("gold_block")),
        Conversion(QUARTZ, 4, Item.of("quartz_block")),
    ).map(::ConversionStep)

    /**
     * Minecraft's own steps, with the [economy]'s conversions in their place where it names the same one.
     */
    @JvmStatic
    public fun catalogFor(economy: Economy): List<ConversionStep> {
        val fuel = fuelCost(economy)
        val steps = STANDARD.associateByTo(LinkedHashMap()) { it.conversion.input to it.conversion.output }
        for (conversion in economy.conversions) {
            val kind = steps[conversion.input to conversion.output]?.kind ?: ProcessingKind.CRAFT
            steps[conversion.input to conversion.output] = ConversionStep(conversion, kind)
        }
        return steps.values.map {
            val free = it.kind == ProcessingKind.CRAFT || it.conversion.processingCost > 0.0
            if (free) it else it.copy(fuelCost = fuel)
        }
    }

    @JvmStatic
    @JvmOverloads
    public fun bestChain(
        economy: Economy,
        item: Item,
        count: Int,
        steps: List<ConversionStep> = catalogFor(economy),
    ): ChainPlan? = plans(item, count, steps) { output, produced ->
        listOf(Trading.instantSale(economy, output, produced))
    }.filter {
        it.netProfit > 0.0 &&
            (it.steps.isEmpty() || it.netProfit > Trading.instantSale(economy, item, it.consumed).revenue)
    }.maxWithOrNull(compareBy({ it.netProfit }, { it.profitPerMinute }))

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    internal fun plans(
        item: Item,
        count: Int,
        steps: List<ConversionStep>,
        sales: (Item, Int) -> List<Sale>,
    ): List<ChainPlan> {
        val stepsFrom = steps.groupBy { it.conversion.input }
        val plans = ArrayList<ChainPlan>()

        fun visit(output: Item, produced: Int, path: List<ConversionStep>, cost: Double, ticks: Int) {
            val consumed = path.foldRight(produced) { step, left ->
                Math.ceilDiv(left, step.conversion.outputCount) * step.conversion.inputCount
            }
            sales(output, produced).mapTo(plans) {
                ChainPlan(item, path, output, consumed, produced, it, cost, ticks + SALE_TICKS.getValue(it.channel))
            }
            if (path.size == MAX_STEPS) return
            for (step in stepsFrom[output].orEmpty()) {
                val next = step.conversion
                val batches = produced / next.inputCount
                if (batches == 0 || next.output == item || path.any { it.conversion.output == next.output }) continue
                val stepCost = batches * (next.processingCost + step.fuelCost)
                val stepTicks = batches * step.kind.ticksPerBatch
                visit(next.output, batches * next.outputCount, path + step, cost + stepCost, ticks + stepTicks)
            }
        }
        if (count > 0) visit(item, count, emptyList(), 0.0, 0)
        return plans
    }

    private fun fuelCost(economy: Economy): Double {
        val coal = economy.listings
            .filter { it.isBuyable && (it.stack.`is`(Items.COAL) || it.stack.`is`(Items.CHARCOAL)) }
            .minOfOrNull { it.unitPrice }
        return coal?.div(8.0) ?: (Trading.directUnitPrice(economy, Items.DRIED_KELP_BLOCK) / 20.0)
    }

    private const val MAX_STEPS = 3
    private val SALE_TICKS =
        mapOf(SaleChannel.DIRECT_SELL to 20, SaleChannel.BUY_ORDER to 25, SaleChannel.AUCTION_HOUSE to 40)
}
