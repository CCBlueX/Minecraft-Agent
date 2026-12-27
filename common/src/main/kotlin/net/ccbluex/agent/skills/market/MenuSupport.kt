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

import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Inventory
import java.util.function.BooleanSupplier

/**
 * Shared container-menu lifecycle, wait and page-fingerprint helpers for [MenuDriver] and [MenuScanner].
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.runMenuSession(
    abort: BooleanSupplier,
    block: suspend () -> MenuOutcome,
): MenuOutcome = try {
    val outcome = block()
    if (abort.asBoolean && outcome !is MenuOutcome.Interrupted) MenuOutcome.Interrupted("aborted") else outcome
} finally {
    if (body.containerMenu != null) body.closeContainer()
}

/**
 * Runs [block] while ensuring any container opened during the call is closed on exit.
 *
 * @agent gemini-4-neon
 */
internal suspend fun <T> Agent.withMenuCleanup(block: suspend () -> T): T = try {
    block()
} finally {
    if (body.containerMenu != null) body.closeContainer()
}

/**
 * Waits up to [timeoutTicks] for a non-inventory container menu to open.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.waitOpenMenu(timeoutTicks: Int, abort: BooleanSupplier): ContainerMenu? {
    val timedOut = tickConditional(timeoutTicks) {
        takeMovement()
        abort.asBoolean || !body.player.isAlive || body.containerMenu != null
    }
    if (timedOut || abort.asBoolean || !body.player.isAlive) return null
    return body.containerMenu
}

/**
 * Waits for a container menu to open and receive at least one top-container item within [MenuSpec.fillGraceTicks].
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.waitPopulatedMenu(spec: MenuSpec, abort: BooleanSupplier): ContainerMenu? {
    val menu = waitOpenMenu(spec.openTimeoutTicks, abort) ?: return null
    tickConditional(spec.fillGraceTicks) {
        takeMovement()
        val current = body.containerMenu
        abort.asBoolean || !body.player.isAlive || current == null || hasContainerItems(current)
    }
    if (abort.asBoolean || !body.player.isAlive) return null
    return body.containerMenu
}

/**
 * Waits up to [timeoutTicks] for the open container to switch instances or change its top-slot [slotFingerprint].
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.waitMenuRefresh(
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

/**
 * Maps a failed wait to [MenuOutcome.Interrupted] when aborted or dead, else [MenuOutcome.TimedOut].
 *
 * @agent gemini-4-neon
 */
internal fun Agent.interruptedOrTimeout(abort: BooleanSupplier, stage: String): MenuOutcome =
    if (abort.asBoolean || !body.player.isAlive) MenuOutcome.Interrupted("aborted") else MenuOutcome.TimedOut(stage)

/**
 * Returns the first slot in [menu] matching [button], or null.
 *
 * @agent gemini-4-neon
 */
internal fun findButton(menu: ContainerMenu, button: MenuButton): Slot? =
    menu.slots.firstOrNull { button.matches(it) }

/**
 * Whether any top-container slot in [menu] is non-empty.
 *
 * @agent gemini-4-neon
 */
internal fun hasContainerItems(menu: ContainerMenu): Boolean =
    menu.slots.any { !it.isPlayerInventory && !it.item.isEmpty }

/**
 * Whether any top-container slot in [menu] is empty.
 *
 * @agent gemini-4-neon
 */
internal fun hasFreeContainerSlot(menu: ContainerMenu): Boolean =
    menu.slots.any { !it.isPlayerInventory && it.item.isEmpty }

/**
 * Whether the player's main inventory has at least one empty slot.
 *
 * @agent gemini-4-neon
 */
internal fun hasFreeInventorySlot(agent: Agent): Boolean {
    val inventory = agent.body.player.inventory
    return (0 until Inventory.INVENTORY_SIZE).any { inventory.getItem(it).isEmpty }
}

/**
 * Computes a deterministic fingerprint over all top-container slots (item id, count, name and lore).
 *
 * @agent gemini-4-neon
 */
internal fun slotFingerprint(menu: ContainerMenu): Int {
    var hash = 1
    for (slot in menu.slots) {
        if (slot.isPlayerInventory) continue
        hash = 31 * hash + slot.item.item.id.hashCode()
        hash = 31 * hash + slot.item.count
        hash = 31 * hash + (slot.item.hoverName?.hashCode() ?: 0)
        for (line in slot.item.lore) hash = 31 * hash + line.hashCode()
    }
    return hash
}

internal suspend fun Agent.selectPagedTarget(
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

internal suspend fun Agent.clickConfirmIfShown(spec: MenuSpec, abort: BooleanSupplier): Int {
    val confirmButton = spec.confirm ?: return 0
    if (abort.asBoolean || !body.player.isAlive) return 0
    val current = body.containerMenu ?: return 0
    val confirmSlot = findButton(current, confirmButton) ?: return 0
    body.clickContainer(confirmSlot.index, 0, ContainerInput.PICKUP)
    waitTicks(2)
    return 1
}
