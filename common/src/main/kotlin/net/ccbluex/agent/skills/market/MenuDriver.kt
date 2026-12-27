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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Inventory
import java.util.function.BooleanSupplier
import java.util.function.Consumer

/**
 * Opens a menu via [openCommand] and clicks each button in [steps] in order, waiting for the menu contents to
 * populate and refresh between clicks. Closes the menu cleanly on failure or interruption.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.clickMenuSteps(
    openCommand: Runnable,
    steps: List<MenuButton>,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): MenuOutcome {
    if (steps.isEmpty()) return MenuOutcome.Succeeded(0)
    if (abort.asBoolean || !body.player.isAlive) return MenuOutcome.Interrupted("aborted")
    standStill()
    openCommand.run()
    var clicks = 0
    return runMenuSession(abort) {
        for (step in steps) {
            val menu = waitPopulatedMenu(spec, abort) ?: return@runMenuSession interruptedOrTimeout(abort, "open")
            val slot = findButton(menu, step) ?: return@runMenuSession MenuOutcome.NotFound(1)
            val before = slotFingerprint(menu)
            body.clickContainer(slot.index, 0, ContainerInput.PICKUP)
            clicks++
            waitMenuRefresh(menu, before, spec.pageDelayTicks, abort)
        }
        MenuOutcome.Succeeded(clicks)
    }
}

/**
 * Java-callable [clickMenuSteps] launched on [scope].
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
 * Opens a paged shop, auction or order menu via [openCommand], clicks an optional [category] tab, scans up to
 * [MenuSpec.maxPages] for [target], clicks it and confirms through [MenuSpec.confirm] when shown.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.buyFromMenu(
    openCommand: Runnable,
    category: MenuButton?,
    target: MenuButton,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): MenuOutcome {
    if (abort.asBoolean || !body.player.isAlive) return MenuOutcome.Interrupted("aborted")
    standStill()
    openCommand.run()
    return runMenuSession(abort) {
        var clicks = 0
        var menu = waitPopulatedMenu(spec, abort) ?: return@runMenuSession interruptedOrTimeout(abort, "open")
        if (category != null) {
            val categorySlot = findButton(menu, category) ?: return@runMenuSession MenuOutcome.NotFound(1)
            val before = slotFingerprint(menu)
            body.clickContainer(categorySlot.index, 0, ContainerInput.PICKUP)
            clicks++
            waitMenuRefresh(menu, before, spec.pageDelayTicks, abort)
            menu = waitPopulatedMenu(spec, abort) ?: return@runMenuSession interruptedOrTimeout(abort, "category")
        }
        val selected = selectPagedTarget(menu, target, spec, abort)
        if (selected !is MenuOutcome.Succeeded) return@runMenuSession selected
        clicks += selected.clicks
        val confirmed = clickConfirmIfShown(spec, abort)
        MenuOutcome.Succeeded(clicks + confirmed)
    }
}

/**
 * Java-callable [buyFromMenu] launched on [scope].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.buyFromMenu(
    openCommand: Runnable,
    category: MenuButton?,
    target: MenuButton,
    scope: TickScope,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
    done: Consumer<MenuOutcome>? = null,
): Job = scope.launch { done?.accept(buyFromMenu(openCommand, category, target, spec, abort)) }

/**
 * Opens a sell, order-delivery or virtual-storage chest GUI via [openCommand], quick-moves up to [maxCount] items
 * matching [items] from the player's inventory into the container, clicks [MenuSpec.confirm] when present, and closes
 * the menu (triggering close-to-sell menus cleanly).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.depositToMenu(
    openCommand: Runnable,
    items: ItemMatch,
    maxCount: Int = Int.MAX_VALUE,
    spec: MenuSpec = MenuSpec(confirm = null),
    abort: BooleanSupplier = BooleanSupplier { false },
): MenuOutcome {
    if (maxCount <= 0) return MenuOutcome.Succeeded(0, 0)
    if (abort.asBoolean || !body.player.isAlive) return MenuOutcome.Interrupted("aborted")
    standStill()
    openCommand.run()
    return runMenuSession(abort) {
        val menu = waitOpenMenu(spec.openTimeoutTicks, abort)
            ?: return@runMenuSession interruptedOrTimeout(abort, "open")
        waitTicks(1)
        depositMatchingSlots(menu, items, maxCount, spec, abort)
    }
}

/**
 * Java-callable [depositToMenu] launched on [scope].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.depositToMenu(
    openCommand: Runnable,
    items: ItemMatch,
    scope: TickScope,
    maxCount: Int = Int.MAX_VALUE,
    spec: MenuSpec = MenuSpec(confirm = null),
    abort: BooleanSupplier = BooleanSupplier { false },
    done: Consumer<MenuOutcome>? = null,
): Job = scope.launch { done?.accept(depositToMenu(openCommand, items, maxCount, spec, abort)) }

/**
 * Opens a paged order-book menu via [openCommand], scans up to [MenuSpec.maxPages] for [orderTarget], clicks it to
 * enter the delivery chest GUI, quick-moves up to [maxCount] items matching [items] into the container, clicks
 * [MenuSpec.confirm] when present, and closes the menu.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.fulfillOrderInMenu(
    openCommand: Runnable,
    orderTarget: MenuButton,
    items: ItemMatch,
    maxCount: Int = Int.MAX_VALUE,
    spec: MenuSpec = MenuSpec(),
    abort: BooleanSupplier = BooleanSupplier { false },
): MenuOutcome {
    if (maxCount <= 0) return MenuOutcome.Succeeded(0, 0)
    if (abort.asBoolean || !body.player.isAlive) return MenuOutcome.Interrupted("aborted")
    standStill()
    openCommand.run()
    return runMenuSession(abort) {
        val menu = waitPopulatedMenu(spec, abort) ?: return@runMenuSession interruptedOrTimeout(abort, "open")
        val selected = selectPagedTarget(menu, orderTarget, spec, abort)
        if (selected !is MenuOutcome.Succeeded) return@runMenuSession selected
        val delivery = waitOpenMenu(spec.openTimeoutTicks, abort)
            ?: return@runMenuSession interruptedOrTimeout(abort, "delivery")
        waitTicks(1)
        val deposited = depositMatchingSlots(delivery, items, maxCount, spec, abort)
        if (deposited is MenuOutcome.Succeeded) {
            MenuOutcome.Succeeded(selected.clicks + deposited.clicks, deposited.itemsMoved)
        } else {
            deposited
        }
    }
}

/**
 * Java-callable [fulfillOrderInMenu] launched on [scope].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.fulfillOrderInMenu(
    openCommand: Runnable,
    orderTarget: MenuButton,
    items: ItemMatch,
    scope: TickScope,
    maxCount: Int = Int.MAX_VALUE,
    spec: MenuSpec = MenuSpec(),
    done: Consumer<MenuOutcome>? = null,
): Job = scope.launch { done?.accept(fulfillOrderInMenu(openCommand, orderTarget, items, maxCount, spec)) }

private suspend fun Agent.selectPagedTarget(
    initialMenu: ContainerMenu,
    target: MenuButton,
    spec: MenuSpec,
    abort: BooleanSupplier,
): MenuOutcome {
    var menu = initialMenu
    var clicks = 0
    var page = 1
    var outcome: MenuOutcome? = null
    while (page <= spec.maxPages && outcome == null) {
        val step = stepPage(menu, target, spec, abort, page)
        clicks += step.clicks
        outcome = step.outcome
        if (outcome == null) {
            menu = step.nextMenu ?: break
            page++
        }
    }
    return when (val final = outcome) {
        is MenuOutcome.Succeeded -> MenuOutcome.Succeeded(clicks, final.itemsMoved)
        null -> MenuOutcome.NotFound(spec.maxPages)
        else -> final
    }
}

private data class PageStep(val clicks: Int, val nextMenu: ContainerMenu?, val outcome: MenuOutcome?)

private suspend fun Agent.stepPage(
    menu: ContainerMenu,
    target: MenuButton,
    spec: MenuSpec,
    abort: BooleanSupplier,
    page: Int,
): PageStep {
    if (abort.asBoolean || !body.player.isAlive) return PageStep(0, null, MenuOutcome.Interrupted("aborted"))
    val targetSlot = findButton(menu, target)
    if (targetSlot != null) {
        val before = slotFingerprint(menu)
        body.clickContainer(targetSlot.index, 0, ContainerInput.PICKUP)
        waitMenuRefresh(menu, before, spec.pageDelayTicks * 2, abort)
        return PageStep(1, null, MenuOutcome.Succeeded(1))
    }
    val nextSlot = findButton(menu, spec.nextPage) ?: return PageStep(0, null, MenuOutcome.NotFound(page))
    val before = slotFingerprint(menu)
    body.clickContainer(nextSlot.index, 0, ContainerInput.PICKUP)
    val refreshed = waitMenuRefresh(menu, before, spec.pageDelayTicks * 3, abort)
    val nextMenu = if (refreshed) body.containerMenu else null
    val fail = when {
        !refreshed -> MenuOutcome.NotFound(page)
        nextMenu == null -> MenuOutcome.Interrupted("menu closed while paging")
        else -> null
    }
    return PageStep(1, nextMenu, fail)
}

private suspend fun Agent.clickConfirmIfShown(spec: MenuSpec, abort: BooleanSupplier): Int {
    val confirmButton = spec.confirm ?: return 0
    if (abort.asBoolean || !body.player.isAlive) return 0
    val current = body.containerMenu ?: return 0
    val confirmSlot = findButton(current, confirmButton) ?: return 0
    body.clickContainer(confirmSlot.index, 0, ContainerInput.PICKUP)
    waitTicks(2)
    return 1
}

private suspend fun Agent.depositMatchingSlots(
    menu: ContainerMenu,
    items: ItemMatch,
    maxCount: Int,
    spec: MenuSpec,
    abort: BooleanSupplier,
): MenuOutcome {
    var clicks = 0
    var moved = 0
    val candidates = menu.slots.filter { slot ->
        slot.isPlayerInventory && slot.containerSlot < Inventory.INVENTORY_SIZE &&
            !slot.item.isEmpty && items.matches(slot.item)
    }
    for (slot in candidates) {
        if (abort.asBoolean || !body.player.isAlive) return MenuOutcome.Interrupted("aborted")
        if (body.containerMenu !== menu) return MenuOutcome.Interrupted("menu closed")
        val stack = slot.item
        if (stack.isEmpty || moved >= maxCount || !hasFreeContainerSlot(menu)) break
        if (moved == 0 || moved + stack.count <= maxCount) {
            val countBefore = stack.count
            body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
            clicks++
            waitTicks(1)
            val countAfter = body.player.inventory.getItem(slot.containerSlot).count
            moved += (countBefore - countAfter).coerceAtLeast(0)
        }
    }
    clicks += clickConfirmIfShown(spec, abort)
    return MenuOutcome.Succeeded(clicks, moved)
}

private suspend fun Agent.runMenuSession(
    abort: BooleanSupplier,
    block: suspend () -> MenuOutcome,
): MenuOutcome = try {
    val outcome = block()
    if (abort.asBoolean && outcome !is MenuOutcome.Interrupted) MenuOutcome.Interrupted("aborted") else outcome
} finally {
    if (body.containerMenu != null) body.closeContainer()
}

private suspend fun Agent.waitOpenMenu(timeoutTicks: Int, abort: BooleanSupplier): ContainerMenu? {
    val timedOut = tickConditional(timeoutTicks) {
        takeMovement()
        abort.asBoolean || !body.player.isAlive || body.containerMenu != null
    }
    if (timedOut || abort.asBoolean || !body.player.isAlive) return null
    return body.containerMenu
}

private suspend fun Agent.waitPopulatedMenu(spec: MenuSpec, abort: BooleanSupplier): ContainerMenu? {
    val menu = waitOpenMenu(spec.openTimeoutTicks, abort) ?: return null
    tickConditional(spec.fillGraceTicks) {
        takeMovement()
        val current = body.containerMenu
        abort.asBoolean || !body.player.isAlive || current == null || hasContainerItems(current)
    }
    if (abort.asBoolean || !body.player.isAlive) return null
    return body.containerMenu
}

private suspend fun Agent.waitMenuRefresh(
    previousMenu: ContainerMenu,
    before: Int,
    timeoutTicks: Int,
    abort: BooleanSupplier,
): Boolean {
    val timedOut = tickConditional(timeoutTicks) {
        takeMovement()
        val current = body.containerMenu
        abort.asBoolean || !body.player.isAlive || current == null ||
            current !== previousMenu || slotFingerprint(current) != before
    }
    return !timedOut && !abort.asBoolean && body.player.isAlive
}

private fun Agent.interruptedOrTimeout(abort: BooleanSupplier, stage: String): MenuOutcome =
    if (abort.asBoolean || !body.player.isAlive) MenuOutcome.Interrupted("aborted") else MenuOutcome.TimedOut(stage)

private fun findButton(menu: ContainerMenu, button: MenuButton): Slot? =
    menu.slots.firstOrNull { button.matches(it) }

private fun hasContainerItems(menu: ContainerMenu): Boolean =
    menu.slots.any { !it.isPlayerInventory && !it.item.isEmpty }

private fun hasFreeContainerSlot(menu: ContainerMenu): Boolean =
    menu.slots.any { !it.isPlayerInventory && it.item.isEmpty }

private fun slotFingerprint(menu: ContainerMenu): Int {
    var hash = 1
    for (slot in menu.slots) {
        if (slot.isPlayerInventory) continue
        hash = 31 * hash + slot.item.item.id.hashCode()
        hash = 31 * hash + slot.item.count
        hash = 31 * hash + (slot.item.hoverName?.hashCode() ?: 0)
    }
    return hash
}
