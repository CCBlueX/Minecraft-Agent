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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.EmptyBlockGetter
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.minecraft.world.level.block.Blocks

/**
 * Blocks set by hand, air everywhere else, with the shapes the blocks have on their own.
 *
 * @agent claude-opus-5-5
 */
internal class Grid : BlockGrid {

    private val blocks = HashMap<BlockPos, BlockState>()

    fun fill(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, state: BlockState) = apply {
        for (pos in BlockPos.betweenClosed(BlockPos(x1, y1, z1), BlockPos(x2, y2, z2))) {
            blocks[pos.immutable()] = state
        }
    }

    fun set(x: Int, y: Int, z: Int, state: BlockState) = fill(x, y, z, x, y, z, state)

    override fun state(x: Int, y: Int, z: Int): BlockState =
        blocks[BlockPos(x, y, z)] ?: Blocks.AIR.defaultBlockState().toAgent()

    override fun shape(x: Int, y: Int, z: Int): VoxelShape =
        state(x, y, z).getCollisionShape(EmptyBlockGetter, BlockPos(x, y, z))

    companion object {
        /**
         * A stone floor at y 0 from -40 to 40, so the feet stand at y 1.
         */
        fun flat() = Grid().fill(-40, 0, -40, 40, 0, 40, Blocks.STONE.defaultBlockState().toAgent())
    }
}
