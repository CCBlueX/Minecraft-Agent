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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.terrain.catchesFall
import net.ccbluex.agent.simulation.BlockMap

/**
 * Where a player in the air that falls down lands in water or unharmed within [maxFall] blocks.
 *
 * @agent claude-opus-5-6
 */
internal class Ground(private val terrain: Terrain, private val maxFall: Int) {

    private val blocks = BlockMap<Boolean>()

    fun isBelow(x: Double, y: Double, z: Double): Boolean = isBelow(Mth.floor(x), Mth.floor(y), Mth.floor(z))

    private fun isBelow(x: Int, y: Int, z: Int): Boolean = blocks[x, y, z]
        ?: terrain.catchesFall(x, y.toDouble(), z, maxFall).also { blocks[x, y, z] = it }
}
