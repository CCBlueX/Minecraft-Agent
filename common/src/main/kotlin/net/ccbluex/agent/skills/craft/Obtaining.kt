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

package net.ccbluex.agent.skills.craft

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import net.ccbluex.agent.world.item.Recipes
import net.ccbluex.agent.world.item.SmeltingRecipe
import kotlin.math.max

/**
 * The next step to carry [count] of [items], counted together, from the stacks [carried] in the 36 slots of the main
 * inventory, as no menu reaches the others, and whether a crafting table and a furnace stand near; null when it
 * carries them already. [recipes], as [net.ccbluex.agent.skills.AgentBody]
 * has them, break it down: an iron pickaxe needs ingots, ingots need raw iron, a furnace and fuel, raw iron a stone
 * pickaxe, and so on down to logs; the cheapest way wins and its cheapest step comes first. Asks nothing of the world,
 * so a plan made after a restart goes on from what the inventory holds.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public fun nextStep(
    items: Set<Item>,
    count: Int,
    recipes: Recipes,
    carried: List<ItemStack>,
    tableNear: Boolean,
    furnaceNear: Boolean,
): Step? {
    val stock = Stock(recipes, carried, tableNear, furnaceNear)
    return if (stock.count(items) >= count) null else Obtaining(stock, items).nextStep(items, count)
}

/**
 * What a plan starts from.
 *
 * @agent claude-opus-5-6
 */
internal class Stock(
    val recipes: Recipes,
    val carried: List<ItemStack>,
    val tableNear: Boolean,
    val furnaceNear: Boolean,
) {

    private val counts = carried.groupingBy { it.item }.fold(0) { count, stack -> count + stack.count }

    fun count(items: Set<Item>): Int = items.sumOf { counts[it] ?: 0 }
}

/**
 * One plan over a snapshot of the inventory, in which everything needed takes its share of [supplies].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Obtaining(private val stock: Stock, wanted: Set<Item>) {

    private class Open(val item: Item, val way: Way, val times: Int, val cost: Double) {
        val yields: Int get() = times * way.yields
    }

    private val ways = Ways(wanted, stock)
    private var supplies = Supplies(stock.carried)

    fun nextStep(items: Set<Item>, count: Int): Step =
        make(Need(items, count, isConsumed = true), supplies.take(items, count), Int.MAX_VALUE)

    /**
     * The first step to the [missing] ones of [need], made of what comes before the rank [before] or lies there: the
     * cheapest ways together, else one that makes all of them. Towards the goal itself the first way will do.
     */
    private fun make(need: Need, missing: Int, before: Int): Step {
        val open = open(need.items, missing, before).sortedBy { expense(it, need) }
        val untouched = supplies.copy()
        val steps = ArrayList<Step>()
        var lacking = missing
        for (next in open) {
            val most = minOf(Math.ceilDiv(lacking, next.way.yields), next.times)
            val times = setOf(most, 1).firstOrNull { start(next, it, need, before)?.let(steps::add) == true }
            lacking -= (times ?: 0) * next.way.yields
            if (lacking <= 0 || before == Int.MAX_VALUE && times != null) return steps.minBy(::cost)
        }
        val whole = if (steps.isEmpty()) emptyList() else open.filter { it.yields >= missing }
        return whole.firstNotNullOfOrNull {
            supplies = untouched.copy()
            start(it, Math.ceilDiv(missing, it.way.yields), need, before)
        } ?: Step.Stuck("no way to get ${need.items.take(3).joinToString("/") { it.id.removePrefix("minecraft:") }}")
    }

    /**
     * What decides between ways to [need]: to keep a tool, its plain price, so no diamonds go into one that only has
     * to be there.
     */
    private fun expense(open: Open, need: Need): Double = when {
        need.isConsumed -> open.cost
        else -> ways.price(setOf(open.item), Int.MAX_VALUE) ?: Double.MAX_VALUE
    }

    private fun open(items: Set<Item>, missing: Int, before: Int): List<Open> = items.flatMap { item ->
        ways.of(item).mapNotNull { estimate(item, it, missing, before) }
    }

    /**
     * What [way] costs per item, as often as it takes or as what lies there allows; null where it leads nowhere.
     */
    private fun estimate(item: Item, way: Way, missing: Int, before: Int): Open? {
        val rank = ways.rank(item)
        val prices = ways.needs(way).associateWith { if (rank < before) ways.price(it.items, rank) else null }
        val most = Math.ceilDiv(missing, way.yields)
        val there = prices.filter { (need, price) -> need.isConsumed && price == null }.keys
        val limit = there.fold(most) { times, need -> minOf(times, supplies.count(need) / need.count) }
        return setOf(most, limit).firstNotNullOfOrNull { times ->
            val made = minOf(times * way.yields, missing)
            val costs = prices.mapNotNull { (need, price) -> cost(need, times, price, isMade = rank < before) }
            val isPossible = costs.size == prices.size && (made == missing || before > 0 && made > 0)
            if (isPossible) Open(item, way, times, (way.cost * times + costs.sum()) / made) else null
        }
    }

    /**
     * What the missing ones of [need] cost at a [price] each, or where this [isMade] what it takes to make them of
     * what lies there, if that is less; null when nothing leads to them.
     */
    private fun cost(need: Need, times: Int, price: Double?, isMade: Boolean): Double? {
        val lacking = (if (need.isConsumed) need.count * times else 1) - supplies.count(need)
        if (lacking <= 0) return 0.0
        val ready = if (isMade) open(need.items, lacking, 0).map { it.cost } else emptyList()
        return (ready + listOfNotNull(price)).minOrNull()?.times(lacking)
    }

    /**
     * The step to what [open] makes of [need] in [times]; null when it leads nowhere, which uses up nothing.
     */
    private fun start(open: Open, times: Int, need: Need, before: Int): Step? {
        val untouched = supplies.copy()
        val step = start(open.item, open.way, times, before)
        if (step is Step.Stuck) supplies = untouched else supplies.add(need, open.item, step)
        return step.takeIf { it !is Step.Stuck }
    }

    /**
     * The cheapest step towards what [way] needs, or [way] itself when all of it is there.
     */
    private fun start(item: Item, way: Way, times: Int, before: Int): Step {
        val rank = ways.rank(item).takeIf { it < before } ?: 0
        val missing = ways.needs(way).associateWith {
            if (it.isConsumed) supplies.take(it.items, it.count * times) else supplies.keep(it.items)
        }
        val steps = ArrayList<Step>()
        for ((need, count) in missing) {
            val step = if (count > 0) make(need, count, rank) else supplies.awaited(need)
            if (step is Step.Stuck) return step
            step?.let(steps::add)
        }
        if (way is Way.Smelt) fuel(way.recipe, times)?.let(steps::add)
        return steps.minByOrNull(::cost) ?: step(way, times)
    }

    private fun cost(step: Step): Double = when (step) {
        is Step.Stuck -> Double.NEGATIVE_INFINITY
        is Step.Craft -> 0.0
        is Step.Smelt -> 1.0
        is Step.Gather -> step.resource.cost
        is Step.Hunt -> 25.0
    }

    private fun step(way: Way, times: Int): Step = when (way) {
        is Way.Gather -> Step.Gather(way.resource, max(times, way.resource.batch))
        is Way.Hunt -> Step.Hunt(way.prey)
        is Way.Craft -> Step.Craft(way.recipe, times)
        is Way.Smelt -> {
            val input = way.recipe.input.maxBy { stock.count(setOf(it)) }
            val count = minOf(stock.count(setOf(input)), times)
            val ticks = count * way.recipe.ticks
            val fuels = fuels(way.recipe).sortedWith(
                compareByDescending<Pair<ItemStack, Int>> { (stack, left) -> stack.burnTicks * left >= ticks }
                    .thenBy { (stack) -> stack.item in way.recipe.input }
                    .thenByDescending { (stack) -> stack.burnTicks },
            )
            Step.Smelt(setOf(input), count, fuels.map { (stack) -> stack.item }.distinct())
        }
    }

    /**
     * Wood to burn when the fuels do not last for smelting [times] items.
     */
    private fun fuel(recipe: SmeltingRecipe, times: Int): Step? {
        val missing = times * recipe.ticks - fuels(recipe).sumOf { (stack, left) -> stack.burnTicks * left }
        if (missing <= 0) return null
        val burnTicks = Resource.LOGS.drops.maxOfOrNull { it.getDefaultInstance().burnTicks } ?: 0
        if (burnTicks <= 0) return Step.Stuck("no fuel")
        return Step.Gather(Resource.LOGS, max(Math.ceilDiv(missing, burnTicks), Resource.LOGS.batch))
    }

    /**
     * The stacks a player would rather burn than keep, with how many of each the plan has no other use for.
     */
    private fun fuels(recipe: SmeltingRecipe): List<Pair<ItemStack, Int>> =
        supplies.left(stock.carried).filter { (stack, left) ->
            val isCoal = stack.`is`(Items.COAL) || stack.`is`(Items.CHARCOAL)
            (isCoal || stack.`is`(ItemTags.LOGS) || stack.`is`(ItemTags.PLANKS)) && stack.item != recipe.result &&
                stack.burnTicks * left > 0
        }
}
