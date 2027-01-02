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

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape

/**
 * The blocks [PlayerMotion] moves through, looked up by coordinates. Implementations decide what unknown blocks are.
 *
 * @agent claude-opus-5-5
 */
public interface BlockGrid {

    public fun state(x: Int, y: Int, z: Int): BlockState

    /**
     * The collision shape of the block, relative to its corner.
     */
    public fun shape(x: Int, y: Int, z: Int): VoxelShape

    /**
     * Whether the block's face towards [direction] holds water back, as BlockState.isFaceSturdy tells in the game.
     *
     * @agent claude-opus-5-6
     */
    @InternalAgentApi
    public fun isFaceSturdy(x: Int, y: Int, z: Int, direction: Direction): Boolean =
        shape(x, y, z).coversFace(direction)

    /**
     * Increases whenever cached blocks or shapes in this grid may have changed.
     *
     * @agent gemini-4-neon
     */
    @InternalAgentApi
    public val generation: Long
        get() = 0L
}
