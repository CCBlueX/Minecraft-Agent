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
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * Station type required to execute one [ConversionStep].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class ProcessingKind {
    CRAFT,
    SMELT,
    SMOKE,
}

/**
 * One crafting, smelting or smoking hop in a multi-step profit chain with its tick duration and fuel cost per batch.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ConversionStep @JvmOverloads constructor(
    public val conversion: Conversion,
    public val kind: ProcessingKind = ProcessingKind.CRAFT,
    public val ticksPerBatch: Int = CRAFT_TICKS,
    public val fuelCostPerBatch: Double = 0.0,
) {
    public companion object {
        internal const val CRAFT_TICKS = 2
        internal const val SMOKE_TICKS = 100
        internal const val SMELT_TICKS = 200
    }
}

/**
 * Quantitative profit, throughput and liquidation breakdown of a [ChainPlan].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ChainEconomics(
    public val inputConsumed: Int,
    public val outputProduced: Int,
    public val expectedNetProfit: Double,
    public val rawAlternative: Double,
    public val totalTicks: Int,
    public val profitPerMinute: Double,
    public val channel: SaleChannel,
)

/**
 * A multi-step processing and liquidation plan turning [input] through zero or more [steps] into [output].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ChainPlan @JvmOverloads constructor(
    public val input: Item,
    public val steps: List<ConversionStep>,
    public val output: Item,
    public val economics: ChainEconomics,
    public val order: BuyOrder? = null,
)

/**
 * Multi-hop crafting and smelting profit-chain planner: evaluates 0-to-N step conversion chains (for example
 * `kelp -> dried_kelp -> dried_kelp_block`, `bamboo -> bamboo_block`, `sugar_cane -> paper`,
 * `raw_iron -> iron_ingot -> iron_block`, `wheat -> hay_block` / `wheat -> bread`) accounting for fuel cost,
 * tick throughput (`$/min`), category sell multipliers and finite buy-order depth.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object ProfitChains {

    private val IRON_BLOCK: Item = Item.of("iron_block")
    private val RAW_GOLD: Item = Item.of("raw_gold")
    private val GOLD_BLOCK: Item = Item.of("gold_block")
    private val QUARTZ: Item = Item.of("quartz")
    private val QUARTZ_BLOCK: Item = Item.of("quartz_block")
    private const val TICKS_PER_MINUTE = 1200.0
    private const val SELL_OVERHEAD_TICKS = 20
    private const val DEFAULT_MAX_DEPTH = 3

    /**
     * Built-in vanilla conversion catalog covering common SMP cash-crop and ore processing chains.
     */
    @JvmStatic
    public fun standardSteps(fuelCostPerSmelt: Double = 0.0): List<ConversionStep> =
        standardCropSteps(fuelCostPerSmelt) + standardOreSteps(fuelCostPerSmelt)

    private fun standardCropSteps(smokeFuel: Double): List<ConversionStep> = listOf(
        cookStep(Items.KELP, Items.DRIED_KELP, ProcessingKind.SMOKE, smokeFuel),
        craftStep(Items.DRIED_KELP, 9, Items.DRIED_KELP_BLOCK, 1),
        craftStep(Items.BAMBOO, 9, Items.BAMBOO_BLOCK, 1),
        craftStep(Items.SUGAR_CANE, 3, Items.PAPER, 3),
        craftStep(Items.WHEAT, 9, Items.HAY_BLOCK, 1),
        craftStep(Items.WHEAT, 3, Items.BREAD, 1),
        craftStep(Items.HAY_BLOCK, 1, Items.WHEAT, 9),
    )

    private fun standardOreSteps(fuelCostPerSmelt: Double): List<ConversionStep> = listOf(
        cookStep(Items.RAW_IRON, Items.IRON_INGOT, ProcessingKind.SMELT, fuelCostPerSmelt),
        craftStep(Items.IRON_INGOT, 9, IRON_BLOCK, 1),
        cookStep(RAW_GOLD, Items.GOLD_INGOT, ProcessingKind.SMELT, fuelCostPerSmelt),
        craftStep(Items.GOLD_INGOT, 9, GOLD_BLOCK, 1),
        craftStep(QUARTZ, 4, QUARTZ_BLOCK, 1),
    )

    private fun craftStep(input: Item, inputCount: Int, output: Item, outputCount: Int): ConversionStep =
        ConversionStep(
            conversion = Conversion(input, inputCount, output, outputCount),
            kind = ProcessingKind.CRAFT,
            ticksPerBatch = ConversionStep.CRAFT_TICKS,
        )

    private fun cookStep(input: Item, output: Item, kind: ProcessingKind, fuelCost: Double): ConversionStep {
        val ticks = if (kind == ProcessingKind.SMOKE) ConversionStep.SMOKE_TICKS else ConversionStep.SMELT_TICKS
        return ConversionStep(Conversion(input, 1, output, 1), kind, ticks, fuelCost)
    }

    /**
     * Combines [economy]'s declared [Economy.conversions] with [standardSteps] (with explicit economy entries taking
     * precedence for matching `(input, output)` pairs) and estimates fuel cost from [economy] listings when not set.
     */
    @JvmStatic
    @JvmOverloads
    public fun catalogFor(economy: Economy, includeStandard: Boolean = true): List<ConversionStep> {
        val fuelCost = estimateFuelCostPerSmelt(economy)
        val merged = LinkedHashMap<Pair<Item, Item>, ConversionStep>()
        if (includeStandard) {
            for (step in standardSteps(fuelCost)) {
                merged[step.conversion.input to step.conversion.output] = step
            }
        }
        for (conv in economy.conversions) {
            val kind = inferKind(conv)
            val ticks = when (kind) {
                ProcessingKind.CRAFT -> ConversionStep.CRAFT_TICKS
                ProcessingKind.SMOKE -> ConversionStep.SMOKE_TICKS
                ProcessingKind.SMELT -> ConversionStep.SMELT_TICKS
            }
            val extraFuel = if (conv.processingCost > 0.0 || kind == ProcessingKind.CRAFT) 0.0 else fuelCost
            merged[conv.input to conv.output] = ConversionStep(conv, kind, ticks, extraFuel)
        }
        return merged.values.toList()
    }

    /**
     * Evaluates every acyclic chain up to [maxDepth] hops starting from [count] of [item], returning the highest
     * net-profit plan (or highest `$/min` throughput plan when [preferThroughput] is true). Returns null when no
     * profitable liquidation exists.
     */
    @JvmStatic
    @JvmOverloads
    public fun bestChain(
        economy: Economy,
        item: Item,
        count: Int,
        steps: List<ConversionStep> = catalogFor(economy),
        maxDepth: Int = DEFAULT_MAX_DEPTH,
        preferThroughput: Boolean = false,
    ): ChainPlan? {
        if (count <= 0) return null
        val byInput = steps.groupBy { it.conversion.input }
        val rawValue = evaluateLiquidation(economy, item, count).gross
        val candidates = ArrayList<ChainPlan>()
        evaluateChain(economy, item, count, emptyList(), rawValue, 0.0, 0)?.let(candidates::add)
        searchChains(
            SearchContext(economy, byInput, item, rawValue, maxDepth.coerceAtLeast(0), candidates),
            ChainCursor(item, count, emptyList(), setOf(item), 0.0, 0),
        )
        return if (preferThroughput) {
            candidates.maxWithOrNull(
                compareBy<ChainPlan> { it.economics.profitPerMinute }
                    .thenBy { it.economics.expectedNetProfit },
            )
        } else {
            candidates.maxWithOrNull(
                compareBy<ChainPlan> { it.economics.expectedNetProfit }
                    .thenBy { it.economics.profitPerMinute },
            )
        }
    }

    /**
     * Compares all [candidates] crops/commodities using their best multi-hop conversion chain and harvest rate
     * [yieldPerMinute], returning the strategy with the highest sustainable `$/min` profit rate.
     */
    @JvmStatic
    @JvmOverloads
    public fun bestStrategy(
        economy: Economy,
        candidates: Collection<Item>,
        yieldPerMinute: Map<Item, Int> = emptyMap(),
        steps: List<ConversionStep> = catalogFor(economy),
        maxDepth: Int = DEFAULT_MAX_DEPTH,
    ): ChainPlan? = candidates
        .mapNotNull { item ->
            val probe = (yieldPerMinute[item] ?: 64).coerceAtLeast(1)
            val plan = bestChain(economy, item, probe, steps, maxDepth, preferThroughput = false)
                ?: return@mapNotNull null
            val harvestTicks = TICKS_PER_MINUTE.toInt()
            val combinedTicks = (harvestTicks + plan.economics.totalTicks).coerceAtLeast(1)
            val sustainedPerMin = plan.economics.expectedNetProfit / (combinedTicks / TICKS_PER_MINUTE)
            plan.copy(
                economics = plan.economics.copy(
                    totalTicks = combinedTicks,
                    profitPerMinute = sustainedPerMin,
                ),
            )
        }
        .maxByOrNull { it.economics.profitPerMinute }

    private fun searchChains(ctx: SearchContext, cursor: ChainCursor) {
        if (cursor.path.size >= ctx.maxDepth) return
        val outgoing = ctx.byInput[cursor.currentItem].orEmpty()
        for (step in outgoing) {
            val conv = step.conversion
            if (conv.inputCount <= 0 || conv.outputCount <= 0) continue
            if (conv.output in cursor.visited || cursor.quantity < conv.inputCount) continue
            val batches = cursor.quantity / conv.inputCount
            val produced = batches * conv.outputCount
            val stepCost = batches * (conv.processingCost + step.fuelCostPerBatch)
            val stepTicks = batches * step.ticksPerBatch
            val nextPath = cursor.path + step
            val nextCost = cursor.accumCost + stepCost
            val nextTicks = cursor.accumTicks + stepTicks
            val consumed = consumedInputFor(ctx.rootItem, nextPath, produced)
            val rawBaseline = evaluateLiquidation(ctx.economy, ctx.rootItem, consumed).gross
            evaluateChain(ctx.economy, ctx.rootItem, produced, nextPath, rawBaseline, nextCost, nextTicks)
                ?.takeIf { it.economics.expectedNetProfit > rawBaseline }
                ?.let(ctx.out::add)
            searchChains(
                ctx,
                ChainCursor(conv.output, produced, nextPath, cursor.visited + conv.output, nextCost, nextTicks),
            )
        }
    }

    private fun evaluateChain(
        economy: Economy,
        rootItem: Item,
        outputQuantity: Int,
        path: List<ConversionStep>,
        rawBaseline: Double,
        totalCost: Double,
        processTicks: Int,
    ): ChainPlan? {
        if (outputQuantity <= 0) return null
        val outputItem = path.lastOrNull()?.conversion?.output ?: rootItem
        val liquidation = evaluateLiquidation(economy, outputItem, outputQuantity)
        val net = liquidation.gross - totalCost
        if (net <= 0.0) return null
        val consumed = consumedInputFor(rootItem, path, outputQuantity)
        val totalTicks = (processTicks + SELL_OVERHEAD_TICKS).coerceAtLeast(1)
        val perMin = net / (totalTicks / TICKS_PER_MINUTE)
        return ChainPlan(
            input = rootItem,
            steps = path,
            output = outputItem,
            economics = ChainEconomics(
                inputConsumed = consumed,
                outputProduced = outputQuantity,
                expectedNetProfit = net,
                rawAlternative = rawBaseline,
                totalTicks = totalTicks,
                profitPerMinute = perMin,
                channel = liquidation.channel,
            ),
            order = liquidation.order,
        )
    }

    private fun consumedInputFor(rootItem: Item, path: List<ConversionStep>, finalOutput: Int): Int {
        if (path.isEmpty()) return finalOutput
        var qty = finalOutput
        for (i in path.indices.reversed()) {
            val conv = path[i].conversion
            val batches = qty / conv.outputCount.coerceAtLeast(1)
            qty = batches * conv.inputCount
        }
        return if (path.first().conversion.input == rootItem) qty else finalOutput
    }

    private fun evaluateLiquidation(economy: Economy, item: Item, quantity: Int): Liquidation {
        val directUnit = Trading.directUnitPrice(economy, item)
        val directGross = quantity * directUnit
        val order = Trading.bestOrderFor(economy, item, quantity)
        if (order != null && order.unitPrice > directUnit) {
            val filled = minOf(quantity, order.remaining)
            val orderGross = filled * order.unitPrice + (quantity - filled) * directUnit
            if (orderGross > directGross) {
                return Liquidation(orderGross, SaleChannel.BUY_ORDER, order)
            }
        }
        return Liquidation(directGross, SaleChannel.DIRECT_SELL, null)
    }

    private fun estimateFuelCostPerSmelt(economy: Economy): Double {
        val coalUnit = economy.listings
            .asSequence()
            .filter { !it.secondaryCurrency && !it.stack.isEmpty && it.price > 0.0 }
            .filter { it.stack.`is`(Items.COAL) || it.stack.`is`(Items.CHARCOAL) }
            .minOfOrNull { it.price / it.stack.count }
        if (coalUnit != null) return coalUnit / 8.0
        val kelpBlockUnit = Trading.directUnitPrice(economy, Items.DRIED_KELP_BLOCK)
        return if (kelpBlockUnit > 0.0) kelpBlockUnit / 20.0 else 0.0
    }

    private fun inferKind(conv: Conversion): ProcessingKind = when {
        conv.input == Items.KELP && conv.output == Items.DRIED_KELP -> ProcessingKind.SMOKE
        conv.input == Items.RAW_IRON && conv.output == Items.IRON_INGOT -> ProcessingKind.SMELT
        conv.input == RAW_GOLD && conv.output == Items.GOLD_INGOT -> ProcessingKind.SMELT
        else -> ProcessingKind.CRAFT
    }

    private data class Liquidation(val gross: Double, val channel: SaleChannel, val order: BuyOrder?)

    private class SearchContext(
        val economy: Economy,
        val byInput: Map<Item, List<ConversionStep>>,
        val rootItem: Item,
        val rawValue: Double,
        val maxDepth: Int,
        val out: MutableList<ChainPlan>,
    )

    private data class ChainCursor(
        val currentItem: Item,
        val quantity: Int,
        val path: List<ConversionStep>,
        val visited: Set<Item>,
        val accumCost: Double,
        val accumTicks: Int,
    )
}
