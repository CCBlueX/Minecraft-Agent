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

import net.ccbluex.agent.world.block.BlockState

/**
 * The blocks of [grid], which stay as they are, kept in a [BlockMap].
 *
 * @agent claude-opus-5-6
 */
internal class BlockCache(private val grid: BlockGrid) : BlockGrid by grid {

    private val states = BlockMap<BlockState>()
    override val generation = 0L

    override fun state(x: Int, y: Int, z: Int): BlockState =
        states[x, y, z] ?: grid.state(x, y, z).also { states[x, y, z] = it }
}
