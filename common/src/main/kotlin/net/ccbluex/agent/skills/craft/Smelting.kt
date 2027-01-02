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
        val smelting = prepareSmelt(menu, input, count, fuels)
        if (smelting <= 0) return taken
        val ticks = smeltTicks(menu)
        if (ticks > 600) {
            menu = keepBusySmelting(furnace, menu, ticks, allows) ?: return taken
        }
        taken += waitSmelted(menu, fuels)
        waitTicks(2)
        taken += takeResult(menu)
        if (body.containerMenu === menu && !menu.slots[FUEL].item.isEmpty) {
            body.click(menu, FUEL, 0, ContainerInput.QUICK_MOVE)
        }
        return taken
    } finally {
        (body.containerMenu as? FurnaceMenu)?.let(::clearCarried)
        body.closeContainer()
    }
}

/**
 * How long a furnace takes for one [item], as long as for most where its recipe is not known.
 *
 * @agent claude-opus-5-6
 */
private fun Agent.smeltTicks(item: Item): Int = body.recipes.smelted(item)?.ticks ?: 200

/** @agent claude-opus-5-6 */
private fun Agent.smeltTicks(menu: FurnaceMenu): Int = menu.slots[INPUT].item.let { smeltTicks(it.item) * it.count }

/**
 * The first of [fuels] the agent carries for what lies in [menu].
 *
 * @agent claude-opus-5-6
 */
private fun Agent.fuel(menu: FurnaceMenu, fuels: List<Item>): ItemStack? {
    val result = body.recipes.smelted(menu.slots[INPUT].item.item)?.result
    return fuels.filter { it != result }.firstNotNullOfOrNull { fuel ->
        carried(menu).map { it.item }.firstOrNull { it.`is`(fuel) && it.burnTicks > 0 }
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
private suspend fun Agent.waitSmelted(menu: FurnaceMenu, fuels: List<Item>): Int {
    var taken = takeResult(menu)
    var isStuck = false
    while (isSmelting(menu) && !isStuck) {
        val isOut = !waitForNext(menu)
        val result = menu.slots[RESULT].item
        if (result.count * 2 >= result.maxStackSize) taken += takeResult(menu)
        isStuck = !refuel(menu, fuels) && isOut
    }
    return taken
}

/**
 * Whether the agent waits by the open [menu] for something in it that still has room for its result.
 *
 * @agent claude-opus-5-6
 */
private fun Agent.isSmelting(menu: FurnaceMenu): Boolean = body.player.isAlive && body.containerMenu === menu &&
    !menu.slots[INPUT].item.isEmpty && menu.slots[RESULT].item.let { it.isEmpty || it.count < it.maxStackSize }

/**
 * Waits for the next result in [menu]; false when none came in time.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.waitForNext(menu: FurnaceMenu): Boolean {
    val smelting = menu.slots[INPUT].item
    val remaining = smelting.count
    val results = menu.slots[RESULT].item.count
    return !tickConditional(smeltTicks(smelting.item) + 100) {
        takeMovement()
        !isSmelting(menu) || menu.slots[INPUT].item.count < remaining || menu.slots[RESULT].item.count > results
    }
}

/**
 * Puts more of [fuels] into [menu] once the last piece burns; whether it did.
 *
 * @agent claude-opus-5-6
 */
private fun Agent.refuel(menu: FurnaceMenu, fuels: List<Item>): Boolean {
    if (!isSmelting(menu) || !menu.slots[FUEL].item.isEmpty) return false
    val fuel = fuel(menu, fuels) ?: return false
    return moveInto(menu, setOf(fuel.item), FUEL, Math.ceilDiv(smeltTicks(menu), fuel.burnTicks)) > 0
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

/**
 * How many results went into the inventory.
 *
 * @agent claude-opus-5-6
 */
private fun Agent.takeResult(menu: FurnaceMenu): Int {
    if (body.containerMenu !== menu) return 0
    val count = menu.slots[RESULT].item.count
    if (count > 0) body.click(menu, RESULT, 0, ContainerInput.QUICK_MOVE)
    return count - menu.slots[RESULT].item.count
}

private const val INPUT = 0
private const val FUEL = 1
private const val RESULT = 2
