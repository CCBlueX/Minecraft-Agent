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

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.build.use
import net.ccbluex.agent.skills.depositStacks
import net.ccbluex.agent.skills.isOffered
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import java.util.function.BooleanSupplier
import java.util.function.Consumer

/**
 * Opens a server's menu and clicks one button after another.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.clickMenuSteps(
    openCommand: Runnable,
    steps: List<MenuButton>,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): MenuOutcome = inMenu(openCommand, spec, abort) {
    for (step in steps) {
        val slot = findButton(openedMenu(spec, abort), step, spec.prices) ?: throw MenuClosed(MenuOutcome.NotFound(1))
        clickButton(slot, spec, abort)
    }
    MenuOutcome.Succeeded(steps.size)
}

/**
 * [clickMenuSteps] for callers without coroutines; [done] gets the outcome.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.clickMenuSteps(
    openCommand: Runnable,
    steps: List<MenuButton>,
    scope: TickScope,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
    done: Consumer<MenuOutcome>? = null,
): Job = scope.launch { done?.accept(clickMenuSteps(openCommand, steps, spec, abort)) }

/**
 * Buys [target] from a menu, through its [category] when it has one, on whichever page it is.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.buyFromMenu(
    openCommand: Runnable,
    category: MenuButton?,
    target: MenuButton,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): MenuOutcome = inMenu(openCommand, spec, abort) {
    val isInCategory = openCategory(category, spec, abort)
    val clicks = clickOnAnyPage(target, spec, abort) + clickConfirm(spec)
    MenuOutcome.Succeeded(if (isInCategory) clicks + 1 else clicks)
}

/**
 * Puts up to [maxCount] of [items] into a menu that takes items, as for selling them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.depositToMenu(
    openCommand: Runnable,
    maxCount: Int = Int.MAX_VALUE,
    spec: MenuSpec = MenuSpec(confirm = null),
    abort: BooleanSupplier = BooleanSupplier { false },
    items: (Slot) -> Boolean,
): MenuOutcome = inMenu(openCommand, spec, abort) { deposit(maxCount, spec, abort, items) }

/**
 * Takes up to [maxCount] of [items] out of a menu.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.withdrawFromMenu(
    openCommand: Runnable,
    maxCount: Int = Int.MAX_VALUE,
    spec: MenuSpec = MenuSpec(confirm = null),
    abort: BooleanSupplier = BooleanSupplier { false },
    items: (Slot) -> Boolean,
): MenuOutcome = inMenu(openCommand, spec, abort) {
    val moved = withdrawStacks(openedMenu(spec, abort), abort, maxCount, wanted = items)
    MenuOutcome.Succeeded(moved, moved)
}

/**
 * Selects [order] in the list of orders and delivers up to [maxCount] of [items] to it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.fulfillOrderInMenu(
    openCommand: Runnable,
    order: MenuButton,
    maxCount: Int = Int.MAX_VALUE,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
    items: (Slot) -> Boolean,
): MenuOutcome = inMenu(openCommand, spec, abort) {
    clickOnAnyPage(order, spec, abort)
    deposit(maxCount, spec, abort, items)
}

private class MenuClosed(val outcome: MenuOutcome) : Exception()

/**
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.inMenu(
    openCommand: Runnable,
    spec: MenuSpec,
    abort: BooleanSupplier,
    use: suspend () -> MenuOutcome,
): MenuOutcome {
    if (abort.asBoolean || !body.player.isAlive) return MenuOutcome.Interrupted("aborted")
    standStill()
    openCommand.run()
    return try {
        val isTimedOut = tickConditional(spec.openTimeoutTicks) {
            takeMovement()
            abort.asBoolean || !body.player.isAlive || body.containerMenu != null
        }
        val outcome = if (isTimedOut) MenuOutcome.TimedOut("open") else use()
        if (abort.asBoolean) MenuOutcome.Interrupted("aborted") else outcome
    } catch (closed: MenuClosed) {
        if (abort.asBoolean) MenuOutcome.Interrupted("aborted") else closed.outcome
    } finally {
        if (body.containerMenu != null) body.closeContainer()
    }
}

/**
 * The menu once the server has filled it.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.openedMenu(spec: MenuSpec, abort: BooleanSupplier): ContainerMenu {
    tickConditional(spec.fillGraceTicks) {
        takeMovement()
        abort.asBoolean || !body.player.isAlive || body.containerMenu?.slots?.any { it.isOffered } ?: true
    }
    return body.containerMenu ?: throw MenuClosed(MenuOutcome.Interrupted("menu closed"))
}

/**
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.openCategory(category: MenuButton?, spec: MenuSpec, abort: BooleanSupplier): Boolean {
    if (category == null) return false
    val slot = findButton(openedMenu(spec, abort), category, spec.prices) ?: throw MenuClosed(MenuOutcome.NotFound(1))
    clickButton(slot, spec, abort)
    return true
}

/**
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal fun findButton(menu: ContainerMenu, button: MenuButton, prices: PriceParser = PriceParser.DEFAULT): Slot? =
    menu.slots.firstOrNull { button.matches(it, prices) }

/**
 * Clicks and waits for the menu to change; false when it stays the same.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.clickButton(slot: Slot, spec: MenuSpec, abort: BooleanSupplier): Boolean {
    val menu = body.containerMenu ?: return false
    val before = contentsOf(menu)
    body.clickContainer(slot.index, 0, ContainerInput.PICKUP)
    return !tickConditional(spec.pageDelayTicks * 3) {
        takeMovement()
        val current = body.containerMenu
        abort.asBoolean || !body.player.isAlive || current !== menu || contentsOf(current) != before
    }
}

/**
 * @agent claude-opus-5-6
 */
internal fun contentsOf(menu: ContainerMenu): List<Any?> = menu.slots
    .filter { !it.isPlayerInventory }
    .map { listOf(it.item.item, it.item.count, it.item.hoverName, it.item.lore) }

private suspend fun Agent.clickOnAnyPage(target: MenuButton, spec: MenuSpec, abort: BooleanSupplier): Int {
    for (page in 1..spec.maxPages) {
        val menu = openedMenu(spec, abort)
        val slot = findButton(menu, target, spec.prices)
        if (slot != null) {
            clickButton(slot, spec, abort)
            return page
        }
        val next = findButton(menu, spec.nextPage, spec.prices)
        if (next == null || !clickButton(next, spec, abort)) throw MenuClosed(MenuOutcome.NotFound(page))
    }
    throw MenuClosed(MenuOutcome.NotFound(spec.maxPages))
}

private suspend fun Agent.deposit(
    maxCount: Int,
    spec: MenuSpec,
    abort: BooleanSupplier,
    items: (Slot) -> Boolean,
): MenuOutcome {
    waitTicks(1)
    val menu = body.containerMenu ?: return MenuOutcome.Interrupted("menu closed")
    val moved = depositStacks(menu, abort, maxCount, items)
    return MenuOutcome.Succeeded(moved + clickConfirm(spec), moved)
}

private suspend fun Agent.clickConfirm(spec: MenuSpec): Int {
    val slot = body.containerMenu?.let { menu -> spec.confirm?.let { findButton(menu, it, spec.prices) } } ?: return 0
    body.clickContainer(slot.index, 0, ContainerInput.PICKUP)
    waitTicks(2)
    return 1
}
