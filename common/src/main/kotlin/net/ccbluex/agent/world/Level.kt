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

package net.ccbluex.agent.world

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Clip
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack

/**
 * Where [from] to [to] first enters this shape placed at [pos]; null when it misses.
 *
 * @agent claude-opus-5-5
 */
public fun VoxelShape.clip(from: Vec3, to: Vec3, pos: BlockPos): BlockHitResult? {
    if (isEmpty) return null
    val delta = to.subtract(from)
    if (delta.lengthSqr() < 1.0E-7) return null
    val past = from.add(delta.scale(0.001))
    for (box in toAabbs()) {
        if (box.move(pos).contains(past)) {
            return BlockHitResult(past, Direction.getApproximateNearest(delta.x, delta.y, delta.z).opposite, pos, true)
        }
    }
    val clip = Clip(from, to)
    for (box in toAabbs()) clip.box(box.move(pos))
    val face = clip.face ?: return null
    return BlockHitResult(clip.location(), face, pos, false)
}

/**
 * A level with its entities.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public interface Level : BlockGetter {

    public fun players(): List<Player>

    public fun getEntity(id: Int): Entity?

    /**
     * The entities whose boxes touch [area], but [except], that pass [predicate].
     */
    public fun getEntities(except: Entity?, area: AABB, predicate: (Entity) -> Boolean): List<Entity>

    public fun <T : Entity> getEntitiesOfClass(
        type: Class<T>,
        area: AABB,
        predicate: (T) -> Boolean = { true },
    ): List<T>

    public val worldBorder: WorldBorder

    /**
     * The rules the game running this level moves and fights by.
     */
    public val mechanics: Mechanics
        get() = Mechanics.MODERN

    /**
     * The dimension's id, such as `minecraft:the_nether`.
     */
    public fun dimension(): String

    public fun hasCeiling(): Boolean

    /**
     * Whether water poured at [pos] is gone at once, as in the Nether.
     *
     * @agent claude-opus-5-6
     */
    public fun waterEvaporates(pos: BlockPos): Boolean = dimension() == NETHER

    /**
     * Whether a respawn anchor at [pos] sets the spawn instead of blowing up. Clients are not told, so there only the
     * Nether counts.
     *
     * @agent claude-opus-5-6
     */
    public fun respawnAnchorWorks(pos: BlockPos): Boolean = dimension() == NETHER

    public fun hasChunk(chunkX: Int, chunkZ: Int): Boolean

    public fun hasChunkAt(x: Int, z: Int): Boolean = hasChunk(x shr 4, z shr 4)

    public fun hasChunkAt(pos: BlockPos): Boolean = hasChunkAt(pos.x, pos.z)

    public fun isLoaded(pos: BlockPos): Boolean = hasChunkAt(pos)

    /**
     * The y above the highest block that blocks motion or holds liquid, as the game's MOTION_BLOCKING height map.
     */
    public fun getHeight(x: Int, z: Int): Int = getHeight(Heightmap.MOTION_BLOCKING, x, z)

    /**
     * The y above the highest block [heightmap] counts; an adapter without that map answers the plain one.
     */
    public fun getHeight(heightmap: Heightmap, x: Int, z: Int): Int

    /**
     * Whether it is night or dark enough for monsters to spawn out in the open, as the game tells it.
     */
    public val isDarkOutside: Boolean

    /**
     * Whether it is day and the sky bright, as the game tells it.
     */
    public val isBrightOutside: Boolean

    /**
     * The time of day in ticks, counted on over the days: 0 at sunrise, 12000 at sunset.
     */
    public val dayTime: Long

    /**
     * Whether the sun is nearing the horizon so a villager begins heading to bed (11000..13500 ticks of the day).
     *
     * @agent gemini-4-neon
     */
    public val isEvening: Boolean
        get() = Math.floorMod(dayTime, TICKS_PER_DAY) in 11000L..13500L

    /**
     * The collision shapes of the blocks [box] touches, moved to where they are, as [entity] meets them.
     */
    public fun getBlockCollisions(entity: Entity?, box: AABB): Iterable<VoxelShape>

    public fun noBlockCollision(entity: Entity?, box: AABB): Boolean =
        !getBlockCollisions(entity, box).iterator().hasNext()

    /**
     * The positions of the block entities of kind [type] in the loaded chunk [chunkX] [chunkZ].
     */
    public fun blockEntities(chunkX: Int, chunkZ: Int, type: BlockEntityType): List<BlockPos>

    /**
     * The positions of the blocks from [minY] to [maxY] in the loaded chunk [chunkX] [chunkZ] whose state [test]
     * accepts; empty where the chunk is not loaded. Where the game keeps a palette per section, sections it rules out
     * are skipped before any block is read.
     */
    public fun findBlocks(chunkX: Int, chunkZ: Int, minY: Int, maxY: Int, test: (BlockState) -> Boolean): List<BlockPos>

    /**
     * The text of every sign in the loaded chunk [chunkX] [chunkZ], one string per line, by the sign's position.
     */
    public fun signs(chunkX: Int, chunkZ: Int): Map<BlockPos, List<String>>

    /**
     * The state [stack] places when clicked on [hit] by a sneaking player looking with [rotation], as the game decides
     * it, so no block clicked on takes the click instead; null where it places no block or the adapter does not tell.
     */
    public fun placedState(stack: ItemStack, hit: BlockHitResult, rotation: ViewRotation): BlockState? = null

    /**
     * Where players spawn when they have no bed.
     */
    public val respawnPos: BlockPos

    /**
     * A copy of the blocks from [minX] [minY] [minZ] to [maxX] [maxY] [maxZ] for a search off the game thread; take it
     * on the game thread.
     */
    public fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks

    public companion object {
        public const val OVERWORLD: String = "minecraft:overworld"
        public const val NETHER: String = "minecraft:the_nether"
        public const val END: String = "minecraft:the_end"

        /**
         * Game ticks in one full Minecraft day-night cycle.
         *
         * @agent gemini-4-neon
         */
        public const val TICKS_PER_DAY: Long = 24000L
    }
}

/**
 * @agent claude-opus-5-5
 */
public interface WorldBorder {
    public val minX: Double
    public val minZ: Double
    public val maxX: Double
    public val maxZ: Double
    public val centerX: Double get() = (minX + maxX) / 2.0
    public val centerZ: Double get() = (minZ + maxZ) / 2.0

    /**
     * Whether the border is closing in.
     */
    public val isShrinking: Boolean

    public fun isWithinBounds(x: Double, z: Double): Boolean = x >= minX && x < maxX && z >= minZ && z < maxZ

    public fun isWithinBounds(pos: BlockPos): Boolean = isWithinBounds(pos.x.toDouble(), pos.z.toDouble())
}

/**
 * How the game's height maps count blocks; each answers the y above the highest block it counts.
 *
 * @agent claude-sonnet-5-5
 */
public enum class Heightmap { MOTION_BLOCKING, MOTION_BLOCKING_NO_LEAVES }
