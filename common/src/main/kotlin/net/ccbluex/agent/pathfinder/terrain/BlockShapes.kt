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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.world.block.Shapes
import net.ccbluex.agent.world.block.Shapes.EPSILON
import net.ccbluex.agent.world.block.VoxelShape

/**
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L398-L473)
 *
 * @agent claude-opus-5-5
 */
internal val FULL: VoxelShape = Shapes.block()

/**
 * Every block [box] reaches into, and the layer below for blocks taller than a block, like fences.
 *
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L447-L455)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal inline fun forEachBlock(box: AABB, action: (x: Int, y: Int, z: Int) -> Unit) {
    for (x in Mth.floor(box.minX + EPSILON)..Mth.floor(box.maxX - EPSILON)) {
        for (z in Mth.floor(box.minZ + EPSILON)..Mth.floor(box.maxZ - EPSILON)) {
            for (y in Mth.floor(box.minY + EPSILON) - 1..Mth.floor(box.maxY - EPSILON)) {
                action(x, y, z)
            }
        }
    }
}

/**
 * Whether this shape, placed in block [x] [y] [z], intersects [box].
 *
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L464-L472)
 *
 * @agent claude-opus-5-5
 */
internal fun VoxelShape.intersects(x: Int, y: Int, z: Int, box: AABB): Boolean {
    if (this === FULL) {
        return box.intersects(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)
    }

    return toAabbs().any {
        box.intersects(it.minX + x, it.minY + y, it.minZ + z, it.maxX + x, it.maxY + y, it.maxZ + z)
    }
}

/**
 * Whether a body [height] tall fits in the middle of block [x] [y] [z] with the feet at its bottom.
 *
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L478-L479)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Terrain.hasRoom(x: Int, y: Int, z: Int, height: Double = this.height) =
    isClear(box(x + 0.5, y.toDouble(), z + 0.5, height))

/**
 * Whether nothing is in the way of feet and head in [x] [y] [z].
 *
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L482-L482)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Terrain.isOpen(x: Int, y: Int, z: Int) = isPassable(x, y, z) && isPassable(x, y + 1, z)

/**
 * Whether [box] touches neither solid collision shapes (except [ignored] blocks) nor any liquid.
 *
 * @agent gemini-4-neon
 */
internal fun Terrain.isClear(box: AABB, ignored: List<BlockPos>): Boolean {
    if (ignored.isEmpty()) return isClear(box)
    forEachBlock(box) { x, y, z ->
        if (!containsPos(ignored, x, y, z)) {
            val shape = shape(x, y, z)
            if (!shape.isEmpty && shape.intersects(x, y, z, box)) {
                return false
            }
        }
    }
    return true
}

/**
 * Whether [box] has no solid collisions and touches no liquid.
 *
 * @agent gemini-4-neon
 */
internal fun Terrain.isDryClear(box: AABB): Boolean = isClear(box) && !containsAnyLiquid(box)

/**
 * Whether [box] reaches into no block that hurts and none that is unknown.
 *
 * @agent claude-opus-5-6
 */
internal fun Terrain.isHarmless(box: AABB): Boolean {
    val bottom = Mth.floor(box.minY + EPSILON)
    forEachBlock(box) { x, y, z ->
        if (y >= bottom && shape(x, y, z) === FULL && (!isKnown(x, y, z) || isHazard(x, y, z))) {
            return false
        }
    }
    return true
}

/**
 * Collects moved collision shapes of every non-empty block inside [region].
 *
 * @agent gemini-4-neon
 */
internal fun Terrain.collectColliders(region: AABB): List<VoxelShape> {
    val colliders = ArrayList<VoxelShape>()
    forEachBlock(region) { x, y, z ->
        val shape = shape(x, y, z)
        if (!shape.isEmpty) {
            colliders.add(shape.move(x.toDouble(), y.toDouble(), z.toDouble()))
        }
    }
    return colliders
}

/**
 * Whether [positions] contains the block coordinate ([x], [y], [z]) without allocating a BlockPos or iterator.
 *
 * @agent gemini-4-neon
 */
internal fun containsPos(positions: List<BlockPos>, x: Int, y: Int, z: Int): Boolean {
    for (i in positions.indices) {
        val pos = positions[i]
        if (pos.x == x && pos.y == y && pos.z == z) return true
    }
    return false
}
