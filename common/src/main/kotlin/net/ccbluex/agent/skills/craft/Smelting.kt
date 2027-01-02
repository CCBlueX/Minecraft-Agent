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
import net.ccbluex.agent.skills.CARRIED_SLOTS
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
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.Predicate

/**
 * Smelts up to [count] of [input] in a furnace within 16 blocks, or one it places from the inventory, burning the
 * first of [fuels] it carries, but never what it makes; how many results it took out, with any already waiting there.
 * A furnace done within half a minute it waits by, else it keeps busy near it meanwhile ([keepBusy], mining what
 * [allows] lets it) and comes back for the results.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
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
        val known = input.filterTo(HashSet()) { body.recipes.smelted(it) != null }
        val smelting = prepareSmelt(menu, known, count, fuels)
        if (smelting <= 0) return taken
        val ticks = smeltTicks(menu)
        if (ticks > 600) {
            menu = keepBusySmelting(furnace, menu, ticks, allows) ?: return taken
        }
        taken += waitSmeltAndRefill(menu, fuels)
        waitTicks(2)
        taken += takeResult(menu)
        return taken
    } finally {
        (body.containerMenu as? FurnaceMenu)?.let(::clearCarried)
        body.closeContainer()
    }
}

/**
 * How long the furnace of [menu] takes for everything in it.
 *
 * @agent claude-opus-5-6
 */
private fun Agent.smeltTicks(menu: FurnaceMenu): Int =
    menu.slots[INPUT].item.let { (body.recipes.smelted(it.item)?.ticks ?: 0) * it.count }

/**
 * The first of [fuels] the agent carries for what lies in [menu].
 *
 * @agent claude-opus-5-6
 */
private fun Agent.fuel(menu: FurnaceMenu, fuels: List<Item>): ItemStack? {
    val inventory = body.player.inventory
    val result = body.recipes.smelted(menu.slots[INPUT].item.item)?.result
    return fuels.filter { it != result }.firstNotNullOfOrNull { fuel ->
        CARRIED_SLOTS.map(inventory::getItem).firstOrNull { it.`is`(fuel) && it.burnTicks > 0 }
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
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
    val fuel = fuel(menu, fuels)
    val burning = menu.slots[FUEL].item.let { it.count * it.burnTicks }
    if (burning == 0 && fuel == null) return 0
    if (fuel != null) {
        val needed = Math.ceilDiv(smeltTicks(menu) - burning, fuel.burnTicks)
        if (needed > 0) moveInto(menu, setOf(fuel.item), FUEL, needed)
    }
    return smelting
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun Agent.keepBusySmelting(
    furnace: BlockPos,
    menu: FurnaceMenu,
    ticks: Int,
    allows: Predicate<BlockPos>,
): FurnaceMenu? {
    clearCarried(menu)
    body.closeContainer()
    keepBusy(ticks, allows)
    if (!useBlock(furnace) { body.containerMenu is FurnaceMenu }) return null
    val reopened = body.containerMenu as? FurnaceMenu ?: return null
    standStill()
    waitTicks(2)
    return reopened
}

/**
 * Waits until all in [menu] is smelted; how many results it took out meanwhile, as a full slot stops the furnace.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.waitSmeltAndRefill(menu: FurnaceMenu, fuels: List<Item>): Int {
    var taken = 0
    while (body.player.isAlive && body.containerMenu === menu && !menu.slots[INPUT].item.isEmpty) {
        if (menu.slots[RESULT].item.count >= 32) {
            taken += takeResult(menu)
            waitTicks(1)
        }
        val remaining = menu.slots[INPUT].item.count
        val beforeResult = menu.slots[RESULT].item.count
        val timedOut = tickConditional(smeltTicks(menu) / remaining + 100) {
            takeMovement()
            !body.player.isAlive ||
                body.containerMenu !== menu ||
                menu.slots[INPUT].item.count < remaining ||
                menu.slots[RESULT].item.count > beforeResult
        }
        if (!body.player.isAlive || body.containerMenu !== menu || menu.slots[INPUT].item.isEmpty) break
        if (menu.slots[FUEL].item.isEmpty) {
            val extra = fuel(menu, fuels)
            if (extra != null) {
                moveInto(menu, setOf(extra.item), FUEL, Math.ceilDiv(smeltTicks(menu), extra.burnTicks))
                continue
            }
        }
        if (timedOut) break
    }
    return taken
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

private const val INPUT = 0
private const val FUEL = 1
private const val RESULT = 2
