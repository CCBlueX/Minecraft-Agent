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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.isExposed
import net.ccbluex.agent.skills.gather.isSafeToOpen
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory

/**
 * Digs netherrack around until it carries enough blocks to bridge a lava lake, or none is left in reach. It does not
 * beside a portal, which would take it back.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.digBridgeBlocks() {
    if (isByPortal()) return
    repeat(MAX_ROUNDS) {
        val cells = if (bridgeBlocks() < BRIDGE_BLOCKS) netherrackInReach() else emptyList()
        if (cells.isEmpty() || !body.player.isAlive) return
        listener.step("digging netherrack to bridge with")
        for (cell in cells) {
            if (isSafeToOpen(body.level, listOf(cell))) dig(cell)
        }
        pickUpItems(body.player.position(), radius = PICKUP_RANGE, limitTicks = PICKUP_TICKS)
    }
}

@OptIn(ExperimentalAgentApi::class)
private fun Agent.isByPortal(): Boolean =
    body.level.nearestBlocks(body.player.blockPosition(), PORTAL_RANGE, PORTAL_RANGE, 1) { _, state ->
        state.`is`(Blocks.NETHER_PORTAL)
    }.isNotEmpty()

private fun Agent.bridgeBlocks(): Int {
    val inventory = body.player.inventory
    return (0 until Inventory.INVENTORY_SIZE).map(inventory::getItem)
        .filter { !it.isEmpty && navigator.options.placeableBlocks.isPlaceable(it) }.sumOf { it.count }
}

@OptIn(ExperimentalAgentApi::class)
private fun Agent.netherrackInReach(): List<BlockPos> {
    val feet = body.player.blockPosition()
    return body.level.nearestBlocks(feet, 3, 2, BATCH) { pos, state ->
        state.`is`(Blocks.NETHERRACK) && pos.y >= feet.y && body.level.isExposed(pos)
    }
}

private const val BRIDGE_BLOCKS = 64
private const val PORTAL_RANGE = 6
private const val BATCH = 24
private const val MAX_ROUNDS = 6
private const val PICKUP_RANGE = 5.0
private const val PICKUP_TICKS = 100
