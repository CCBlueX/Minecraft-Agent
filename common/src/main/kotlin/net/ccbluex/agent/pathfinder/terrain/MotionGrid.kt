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
package net.ccbluex.agent.pathfinder.terrain

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.simulation.BlockGrid
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape

/**
 * The blocks of [terrain] as they move a player: hazards, which [Terrain.shape] has as solid blocks for the searches,
 * with the shape they have in the game.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MotionGrid(private val terrain: Terrain) : BlockGrid {

    override val generation: Long
        get() = terrain.generation

    override fun state(x: Int, y: Int, z: Int): BlockState = terrain.state(x, y, z)

    override fun isFaceSturdy(x: Int, y: Int, z: Int, direction: Direction): Boolean =
        terrain.isFaceSturdy(x, y, z, direction)

    override fun shape(x: Int, y: Int, z: Int): VoxelShape = if (terrain.isHazard(x, y, z)) {
        terrain.state(x, y, z).getCollisionShape(terrain.level, BlockPos(x, y, z))
    } else {
        terrain.shape(x, y, z)
    }
}
