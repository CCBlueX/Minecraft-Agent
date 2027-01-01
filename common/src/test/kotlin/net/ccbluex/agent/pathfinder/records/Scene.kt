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

package net.ccbluex.agent.pathfinder.records

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.Columns
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.level.LevelSnapshot
import net.ccbluex.agent.pathfinder.snapshot
import net.ccbluex.agent.v26_4_1.GameBlocks
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.FluidState

/**
 * The blocks of a [TestWorld] between two corners, copied into an array shrunk to what is not air, so a search reads
 * them as fast as a snapshot of the game.
 *
 * @agent claude-opus-5-6
 */
internal class Scene(
    world: TestWorld,
    low: BlockPos,
    high: BlockPos,
    val known: Columns = Columns(),
) : LevelBlocks by world, GameBlocks by world {

    val min: BlockPos
    val size: BlockPos
    private val cells: Array<BlockState>

    init {
        val solid = between(low, high).filter { !world.getBlockState(it).isAir }.toList()
        min = BlockPos(solid.minOf { it.x }, solid.minOf { it.y }, solid.minOf { it.z })
        val max = BlockPos(solid.maxOf { it.x }, solid.maxOf { it.y }, solid.maxOf { it.z })
        size = BlockPos(max.x - min.x + 1, max.y - min.y + 1, max.z - min.z + 1)
        cells = between(min, max).map(world::getBlockState).toList().toTypedArray()
    }

    /**
     * Every block of the box by rising x, then z, then y.
     */
    val states: List<BlockState>
        get() = cells.asList()

    override fun isKnown(x: Int, y: Int, z: Int): Boolean = y in minY..maxY && known.contains(x, z)

    override fun getBlockState(pos: BlockPos): BlockState {
        val x = pos.x - min.x
        val y = pos.y - min.y
        val z = pos.z - min.z
        val isInside = x in 0 until size.x && y in 0 until size.y && z in 0 until size.z
        return if (isInside) cells[(x * size.z + z) * size.y + y] else TestWorld.AIR
    }

    override fun getFluidState(pos: BlockPos): FluidState = getBlockState(pos).fluidState

    /**
     * The same blocks as the game would copy them.
     */
    fun snapshot(): LevelSnapshot = snapshot(min, min.offset(size.x - 1, size.y - 1, size.z - 1), known)

    /**
     * Where a player stands on a full block with both of its blocks free.
     */
    fun footholds(): List<BlockPos> = between(min, min.offset(size.x - 1, size.y, size.z - 1)).filter { pos ->
        val floor = pos.below()
        val isFree = listOf(pos, pos.above()).all {
            val state = getBlockState(it)
            state.fluidState.isEmpty && state.getCollisionShape(this, it).isEmpty
        }
        isFree && getBlockState(floor).isCollisionShapeFullBlock(this, floor)
    }.toList()
}

/**
 * By rising x, then z, then y.
 *
 * @agent claude-opus-5-6
 */
internal fun between(low: BlockPos, high: BlockPos): Sequence<BlockPos> = sequence {
    for (x in low.x..high.x) for (z in low.z..high.z) for (y in low.y..high.y) yield(BlockPos(x, y, z))
}
