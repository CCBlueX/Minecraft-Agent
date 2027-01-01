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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.keepBusy
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.Predicate
import kotlin.math.ceil

/**
 * Smelts up to [count] of [input] in a furnace within 16 blocks, or one it places from the inventory, burning the
 * first of [fuels] it carries; how many results it took out, with any already waiting there. A furnace done within
 * half a minute it waits by, else it keeps busy near it meanwhile ([keepBusy], mining what [allows] lets it) and comes
 * back for the results.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.smelt(
    input: Set<Item>,
    count: Int,
    fuels: List<Item>,
    allows: Predicate<BlockPos> = Predicate { true },
): Int {
    val furnace = openStation(Blocks.FURNACE, Items.FURNACE) { it is FurnaceMenu } ?: return 0
    var menu = body.containerMenu as? FurnaceMenu ?: return 0
    try {
        standStill()
        var taken = takeResult(menu)
        val smelting = prepareSmelt(menu, input, count, fuels)
        if (smelting <= 0) return taken
        if (smelting * SMELT_TICKS > 600) {
            menu = keepBusySmelting(furnace, menu, smelting, allows) ?: return taken
        }
        waitSmeltAndRefill(menu, fuels)
        waitTicks(2)
        taken += takeResult(menu)
        return taken
    } finally {
        closeFurnace()
    }
}

/**
 * Smelts [count] of [input] spread over as many furnaces, in reach or carried, as its fuel feeds, as one smelts a single
 * item at a time, and waits by them; how many results it took out.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.smeltSideBySide(input: Set<Item>, count: Int, fuels: List<Item>): Int {
    val pieces = countOf(fuels.toSet())
    val fed = (minOf(count, FURNACES) downTo 1).firstOrNull { shares(count, it).sumOf(::fuelPieces) <= pieces } ?: 1
    val furnaces = furnaces(fed)
    furnaces.zip(shares(count, furnaces.size)).forEach { (furnace, share) ->
        inFurnace(furnace) { prepareSmelt(it, input, share, fuels) }
    }
    return furnaces.sumOf { furnace ->
        inFurnace(furnace) {
            waitSmeltAndRefill(it, fuels)
            waitTicks(2)
            takeResult(it)
        }
    }
}

/**
 * How many of [count] items each of [furnaces] smelts.
 */
internal fun shares(count: Int, furnaces: Int): List<Int> =
    List(furnaces) { count / furnaces + if (it < count % furnaces) 1 else 0 }

private fun fuelPieces(items: Int): Int = ceil(items * SMELT_TICKS / PLANK_TICKS).toInt()

private suspend fun Agent.furnaces(count: Int): List<BlockPos> {
    val furnaces = body.level.nearestBlocks(body.player.blockPosition(), 3, 2, count) { _, state ->
        state.`is`(Blocks.FURNACE)
    }.toMutableList()
    while (furnaces.size < count) furnaces += placeNearby(Items.FURNACE) ?: break
    return furnaces
}

private suspend fun Agent.inFurnace(furnace: BlockPos, work: suspend (FurnaceMenu) -> Int): Int {
    if (!useBlock(furnace) { body.containerMenu is FurnaceMenu }) return 0
    try {
        standStill()
        return work(body.containerMenu as? FurnaceMenu ?: return 0)
    } finally {
        closeFurnace()
    }
}

private fun Agent.closeFurnace() {
    (body.containerMenu as? FurnaceMenu)?.let(::clearCarried)
    body.closeContainer()
}

/**
 * @agent gemini-4-neon
 */
private suspend fun Agent.prepareSmelt(menu: FurnaceMenu, input: Set<Item>, count: Int, fuels: List<Item>): Int {
    val existing = menu.slots[INPUT].item
    if (existing.isEmpty) {
        moveInto(menu, input, INPUT, count)
    } else if (existing.item !in input) {
        return 0
    }
    val smelting = menu.slots[INPUT].item.count
    if (smelting == 0 || menu.slots[INPUT].item.item !in input) return 0
    val burning = menu.slots[FUEL].item.let { if (it.isEmpty) 0 else it.count * burnTicks(it.item) }
    fun needed(fuel: Item) = ceil((smelting * SMELT_TICKS - burning).toDouble() / burnTicks(fuel)).toInt()
    val usable = fuels.filter { burnTicks(it) > 0 && countOf(setOf(it)) > 0 }
    val fuel = usable.firstOrNull { countOf(setOf(it)) >= needed(it) } ?: usable.firstOrNull()
    if (burning == 0 && fuel == null) return 0
    if (fuel != null && needed(fuel) > 0) moveInto(menu, setOf(fuel), FUEL, needed(fuel))
    return smelting
}

/**
 * @agent gemini-4-neon
 */
private suspend fun Agent.keepBusySmelting(
    furnace: BlockPos,
    menu: FurnaceMenu,
    smelting: Int,
    allows: Predicate<BlockPos>,
): FurnaceMenu? {
    clearCarried(menu)
    body.closeContainer()
    keepBusy(smelting * SMELT_TICKS, allows)
    if (!useBlock(furnace) { body.containerMenu is FurnaceMenu }) return null
    val reopened = body.containerMenu as? FurnaceMenu ?: return null
    standStill()
    waitTicks(2)
    return reopened
}

private suspend fun Agent.waitSmeltAndRefill(menu: FurnaceMenu, fuels: List<Item>) {
    while (body.player.isAlive && body.containerMenu === menu && !menu.slots[INPUT].item.isEmpty) {
        val remaining = menu.slots[INPUT].item.count
        val beforeResult = menu.slots[RESULT].item.count
        val timedOut = tickConditional(SMELT_TICKS + 100) {
            takeMovement()
            !body.player.isAlive ||
                body.containerMenu !== menu ||
                menu.slots[INPUT].item.count < remaining ||
                menu.slots[RESULT].item.count > beforeResult
        }
        if (!body.player.isAlive || body.containerMenu !== menu || menu.slots[INPUT].item.isEmpty) break
        if (menu.slots[FUEL].item.isEmpty) {
            val extra = fuels.firstOrNull { burnTicks(it) > 0 && countOf(setOf(it)) > 0 }
            if (extra != null) {
                val more = ceil(menu.slots[INPUT].item.count * SMELT_TICKS.toDouble() / burnTicks(extra)).toInt()
                moveInto(menu, setOf(extra), FUEL, more)
                continue
            }
        }
        if (timedOut) break
    }
}

/**
 * Moves up to [amount] of [items] from the inventory into [target] of [menu]; how many went in.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private fun Agent.moveInto(menu: ContainerMenu, items: Set<Item>, target: Int, amount: Int): Int {
    var left = amount
    while (left > 0) {
        val source = carried(menu).firstOrNull { it.item.item in items } ?: break
        body.click(menu, source.index, 0, ContainerInput.PICKUP)
        if (menu.carried.count <= left) {
            left -= menu.carried.count
            body.click(menu, target, 0, ContainerInput.PICKUP)
        } else {
            repeat(left) { body.click(menu, target, 1, ContainerInput.PICKUP) }
            left = 0
        }
        putBack(menu, source)
        if (!menu.carried.isEmpty) break
    }
    return amount - left
}

private fun Agent.takeResult(menu: FurnaceMenu): Int {
    val result = menu.slots[RESULT].item
    if (result.isEmpty) return 0
    val count = result.count
    body.click(menu, RESULT, 0, ContainerInput.QUICK_MOVE)
    return count
}

/**
 * How long one of [fuel] burns, in ticks; the game's numbers for the common fuels, and 0 for non-fuels including
 * nether wood stems, hyphae and planks.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public fun burnTicks(fuel: Item): Int {
    val id = fuel.id.removePrefix("minecraft:")
    if (id.startsWith("crimson_") || id.startsWith("warped_") ||
        id.startsWith("stripped_crimson_") || id.startsWith("stripped_warped_")
    ) {
        return 0
    }
    return when {
        fuel == Items.COAL || fuel == Items.CHARCOAL -> 1600
        fuel == Items.COAL_BLOCK -> 16000
        fuel == Items.LAVA_BUCKET -> 20000
        fuel == Items.BLAZE_ROD -> 2400
        fuel == Items.STICK -> 100
        id.endsWith("_planks") || id.endsWith("_log") || id.endsWith("_wood") -> 300
        id.startsWith("wooden_") -> 200
        else -> 0
    }
}

private const val INPUT = 0
private const val FUEL = 1
private const val RESULT = 2

/**
 * A furnace smelts one item in this many ticks.
 */
internal const val SMELT_TICKS = 200
private const val PLANK_TICKS = 300.0

/**
 * How many furnaces one batch is spread over at most.
 */
internal const val FURNACES = 3
