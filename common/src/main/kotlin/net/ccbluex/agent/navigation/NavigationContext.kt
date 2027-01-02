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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.entity.Inventory
import org.slf4j.Logger
import java.util.Random
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool

/**
 * What the parts of a [Navigator] share. [body] holds back the keys pressed in a tick, so the navigator adds
 * sprinting before the host gets them.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class NavigationContext(
    val body: Body,
    val route: RouteReport,
    val options: () -> Options,
    val listener: Listener,
    val logger: Logger,
    val executor: Executor = ForkJoinPool.commonPool(),
) {

    /**
     * Whether the keys of the last tick moved the player, or it sprints.
     */
    var isMoving = false

    /**
     * As [Navigator.safeBridges].
     */
    var safeBridges = false

    /**
     * As [Navigator.guard].
     */
    var guard: ((Input) -> Input)? = null

    /**
     * As [Navigator.canSearch].
     */
    var canSearch: () -> Boolean = { true }

    /**
     * Set by a part waiting for [canClickInventory]: the navigator presses no key this tick.
     */
    var shouldStand = false

    /**
     * The stray of the look from the way walked, ticked once per navigator tick.
     */
    val gaze by lazy { Gaze(Random(body.player.uuid.leastSignificantBits)) }

    /**
     * Whether the player stands still enough for a click in its inventory; moving or sprinting at the click is what
     * anticheats flag, as a player has to open the inventory, which stops them.
     */
    val canClickInventory: Boolean
        get() = !isMoving && !body.player.isSprinting

    /**
     * The hotbar slot that has what lies in inventory [slot], swapped in if need be; null while the player has to
     * stop for that.
     *
     * @agent claude-opus-5-6
     */
    fun toHotbar(slot: Int): Int? {
        if (Inventory.isHotbarSlot(slot)) return slot
        if (!canClickInventory) {
            shouldStand = true
            return null
        }
        return body.player.inventory.suitableHotbarSlot.also { body.swapWithHotbar(slot, it) }
    }
}
