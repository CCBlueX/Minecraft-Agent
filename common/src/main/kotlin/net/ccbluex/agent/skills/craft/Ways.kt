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

import net.ccbluex.agent.skills.gather.Prey
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.world.item.DyeColor
import net.ccbluex.agent.world.item.GridRecipe
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.ccbluex.agent.world.item.SmeltingRecipe
import java.util.PriorityQueue

/**
 * One way to get an item: what it costs a player each time and how many it [yields].
 *
 * @agent claude-opus-5-6
 */
internal sealed interface Way {
    val cost: Double
    val yields: Int get() = 1

    class Gather(val resource: Resource) : Way {
        override val cost: Double get() = resource.cost
    }

    class Hunt(val prey: Prey) : Way {
        override val cost: Double get() = 25.0
    }

    class Craft(val recipe: GridRecipe) : Way {
        override val cost: Double get() = 0.1
        override val yields: Int get() = recipe.count
    }

    class Smelt(val recipe: SmeltingRecipe) : Way {
        override val cost: Double get() = 1.1
        override val yields: Int get() = recipe.count
    }
}

/**
 * What a [Way] takes each time, or only has to be there, as a tool.
 *
 * @agent claude-opus-5-6
 */
internal class Need(val items: Set<Item>, val count: Int, val isConsumed: Boolean)

/**
 * How each item is made, and what that costs a player who has nothing but tools. An item is only made of items priced
 * before it, or of what is there, so no two recipes undo each other.
 *
 * @agent claude-opus-5-6
 */
internal class Ways(wanted: Set<Item>, private val stock: Stock) {

    private class Price(val rank: Int, val cost: Double)

    private class Open(val item: Item, val way: Way, val index: Int, val missing: MutableSet<Need>) {
        var cost = way.cost
        val costPerItem: Long get() = (cost / way.yields * 1000).toLong()
    }

    private val drops = Resource.entries.associateWith { it.drops }
    private val smelting = stock.recipes.smelting
        .filter { recipe -> recipe.input.none { it.getDefaultInstance().maxDamage > 0 } }
        .groupBy { it.result }
    private val ways = HashMap<Item, List<Way>>()
    private val needs = HashMap<Way, List<Need>>()
    private val prices = HashMap<Item, Price>()

    init {
        val items = ArrayList(wanted)
        val open = open(items)
        settle(open, items.asReversed().filter { stock.count(setOf(it)) > 0 }.iterator())
    }

    fun of(item: Item): List<Way> = ways.getOrPut(item) {
        buildList {
            drops.filterValues { item in it }.keys.mapTo(this, Way::Gather)
            if (item == Items.WOOL[DyeColor.WHITE.ordinal]) add(Way.Hunt(Prey.WOOL))
            stock.recipes.of(item).mapTo(this, Way::Craft)
            smelting[item].orEmpty().mapTo(this, Way::Smelt)
        }
    }

    /**
     * What [way] takes, first what only has to be there.
     */
    fun needs(way: Way): List<Need> = needs.getOrPut(way) {
        when (way) {
            is Way.Hunt -> emptyList()
            is Way.Gather -> listOfNotNull(tools(way.resource))
            is Way.Craft -> {
                val table = kept(Items.CRAFTING_TABLE).takeIf { way.recipe.needsTable && !stock.tableNear }
                val ingredients = way.recipe.ingredients.map { (items, count) -> Need(items, count, isConsumed = true) }
                listOfNotNull(table) + ingredients
            }
            is Way.Smelt -> listOfNotNull(
                kept(Items.FURNACE).takeIf { !stock.furnaceNear },
                Need(way.recipe.input.sortedByDescending { stock.count(setOf(it)) }.toSet(), 1, isConsumed = true),
            )
        }
    }

    /**
     * The place of [item] in the order items are made in, the last for one that cannot be had.
     */
    fun rank(item: Item): Int = prices[item]?.rank ?: prices.size

    /**
     * What the cheapest of [items] that come before the rank [before] costs, null when there is none.
     */
    fun price(items: Set<Item>, before: Int): Double? =
        items.mapNotNull(prices::get).filter { it.rank < before }.minOfOrNull { it.cost }

    private fun kept(item: Item) = Need(setOf(item), 1, isConsumed = false)

    private fun tools(resource: Resource): Need? {
        val state = resource.state?.takeIf { it.requiresCorrectToolForDrops() } ?: return null
        if (stock.carried.any { it.isCorrectToolForDrops(state) }) return null
        val tools = Item.all().filter { it.getDefaultInstance().isCorrectToolForDrops(state) }
        return Need(tools.sortedBy { it.id }.toSet(), 1, isConsumed = false)
    }

    /**
     * The ways to [items] and to everything those need, which it adds to them.
     */
    private fun open(items: MutableList<Item>): List<Open> {
        val open = ArrayList<Open>()
        val seen = HashSet(items)
        var at = 0
        while (at < items.size) {
            val item = items[at++]
            for (way in of(item)) {
                val needs = needs(way)
                needs.forEach { need -> need.items.filterTo(items, seen::add) }
                val missing = needs.filterTo(LinkedHashSet()) { it.isConsumed || stock.count(it.items) == 0 }
                open += Open(item, way, open.size, missing)
            }
        }
        return open
    }

    private fun settle(open: List<Open>, owned: Iterator<Item>) {
        val ready = PriorityQueue(compareBy(Open::costPerItem, Open::index))
        val users = HashMap<Item, MutableList<Pair<Open, Need>>>()
        for (way in open) {
            for (need in way.missing) need.items.forEach { users.getOrPut(it, ::ArrayList) += way to need }
            if (way.missing.isEmpty()) ready += way
        }
        while (ready.isNotEmpty() || owned.hasNext()) {
            val next = ready.poll()
            val item = next?.item ?: owned.next()
            if (item in prices) continue
            val cost = (next?.costPerItem ?: 0) / 1000.0
            prices[item] = Price(prices.size, cost)
            for ((way, need) in users.remove(item).orEmpty().filter { (way, need) -> way.missing.remove(need) }) {
                way.cost += need.count * cost
                if (way.missing.isEmpty()) ready += way
            }
        }
    }
}
