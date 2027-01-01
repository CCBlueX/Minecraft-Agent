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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.WorldBorder
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player

/**
 * @agent gemini-4-neon
 */
internal class StubLevel : Level {
    override val mechanics: Mechanics = Mechanics.V1_8
    override val minY: Int = 0
    override val height: Int = 256
    override fun getBlockState(pos: BlockPos): BlockState = error("unused")
    override fun getBlockEntity(pos: BlockPos): BlockEntityType? = null
    override fun getFluidState(pos: BlockPos) = error("unused")
    override fun players(): List<Player> = emptyList()
    override fun getEntity(id: Int): Entity? = null
    override fun getEntities(except: Entity?, area: AABB, predicate: (Entity) -> Boolean): List<Entity> =
        emptyList()
    override fun <T : Entity> getEntitiesOfClass(
        type: Class<T>,
        area: AABB,
        predicate: (T) -> Boolean,
    ): List<T> = emptyList()
    override val worldBorder: WorldBorder = object : WorldBorder {
        override val minX: Double = -1000.0
        override val minZ: Double = -1000.0
        override val maxX: Double = 1000.0
        override val maxZ: Double = 1000.0
        override val isShrinking: Boolean = false
    }
    override fun dimension(): String = Level.OVERWORLD
    override fun hasCeiling(): Boolean = false
    override fun hasChunk(chunkX: Int, chunkZ: Int): Boolean = false
    override fun getHeight(heightmap: Heightmap, x: Int, z: Int): Int = 64
    override val isDarkOutside: Boolean = false
    override val isBrightOutside: Boolean = true
    override val dayTime: Long = 1000L
    override fun getBlockCollisions(entity: Entity?, box: AABB): Iterable<VoxelShape> = emptyList()
    override fun blockEntities(chunkX: Int, chunkZ: Int, type: BlockEntityType): List<BlockPos> = emptyList()
    override fun findBlocks(
        chunkX: Int,
        chunkZ: Int,
        minY: Int,
        maxY: Int,
        test: (BlockState) -> Boolean,
    ): List<BlockPos> = emptyList()
    override fun signs(chunkX: Int, chunkZ: Int): Map<BlockPos, List<String>> = emptyMap()
    override val respawnPos: BlockPos = BlockPos(0, 64, 0)
    override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks =
        error("unused")
}
