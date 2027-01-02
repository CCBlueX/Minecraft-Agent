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

import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack

/**
 * What nobody has a use for yet, while a plan takes its share.
 *
 * @agent claude-opus-5-6
 */
internal class Supplies private constructor(
    private val carried: MutableMap<Item, Int>,
    private val kept: MutableMap<Item, Step?>,
) {

    constructor(carried: List<ItemStack>) : this(HashMap(), HashMap()) {
        for (stack in carried) this.carried.merge(stack.item, stack.count, Int::plus)
    }

    fun copy(): Supplies = Supplies(HashMap(carried), HashMap(kept))

    private fun count(item: Item): Int = ((carried[item] ?: 0) - (if (item in kept) 1 else 0)).coerceAtLeast(0)

    fun count(need: Need): Int =
        if (!need.isConsumed && need.items.any { it in kept }) need.count else need.items.sumOf(::count)

    /**
     * Uses up [count] of [items]; how many are missing.
     */
    fun take(items: Set<Item>, count: Int): Int = items.fold(count) { missing, item ->
        val taken = minOf(count(item), missing)
        if (taken > 0) carried.merge(item, -taken, Int::plus)
        missing - taken
    }

    /**
     * Keeps one of [items], which is used but not used up; 1 when there is none yet.
     */
    fun keep(items: Set<Item>): Int {
        if (items.any { it in kept }) return 0
        kept[items.firstOrNull { count(it) > 0 } ?: return 1] = null
        return 0
    }

    /**
     * From now on [item] is there for [need], once [step] has led to it.
     */
    fun add(need: Need, item: Item, step: Step) {
        if (!need.isConsumed) kept[item] = step
    }

    /**
     * The step towards what [need] keeps, which an earlier part of the plan makes.
     */
    fun awaited(need: Need): Step? = if (need.isConsumed) null else need.items.firstNotNullOfOrNull(kept::get)

    /**
     * Each of [stacks] with how many of it are left.
     */
    fun left(stacks: List<ItemStack>): List<Pair<ItemStack, Int>> {
        val left = HashMap(carried)
        return stacks.map { stack ->
            val count = minOf(stack.count, left[stack.item] ?: 0)
            left.merge(stack.item, -count, Int::plus)
            stack to count
        }
    }
}
