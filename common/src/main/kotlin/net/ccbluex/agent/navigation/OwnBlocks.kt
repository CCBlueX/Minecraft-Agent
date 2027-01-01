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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.item.Item

/**
 * The blocks the player placed last: what is its own it may always break again, as to get out from behind it.
 *
 * @agent claude-opus-5-6
 */
internal class OwnBlocks(private val body: Body) {

    private val placed = object : LinkedHashMap<BlockPos, Item>() {
        override fun removeEldestEntry(eldest: Map.Entry<BlockPos, Item>): Boolean = size > REMEMBERED
    }

    /**
     * Hears of a click at [hit] with what [hand] holds, before the host gets it.
     */
    fun clicked(hand: InteractionHand, hit: BlockHitResult) {
        val player = body.player
        val stack = if (hand == InteractionHand.OFF_HAND) player.offhandItem else player.mainHandItem
        val isReplaced = body.level.getBlockState(hit.blockPos).canBeReplaced()
        val cell = if (isReplaced) hit.blockPos else hit.blockPos.relative(hit.direction)
        if (!stack.isEmpty && body.level.getBlockState(cell).canBeReplaced()) placed[cell.immutable()] = stack.item
    }

    fun contains(cell: BlockPos, state: BlockState): Boolean = placed[cell] == state.block.asItem()

    private companion object {
        const val REMEMBERED = 512
    }
}
