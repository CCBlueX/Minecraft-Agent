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
import net.ccbluex.agent.world.block.VoxelShape
import kotlin.math.abs

/**
 * Height the feet rest at when standing in [x] [y] [z] while treating [broken] blocks as empty; uses the cached
 * [Terrain.standHeight] whenever no block in [broken] touches the standing column.
 *
 * @agent gemini-4-neon
 */
internal fun Terrain.standHeight(x: Int, y: Int, z: Int, broken: List<BlockPos>): Double {
    if (broken.isEmpty() || !touchesColumn(x, y, z, broken)) {
        return standHeight(x, y, z)
    }
    return computeStandHeight(x, y, z, height, broken)
}

/**
 * Whether a fall from [height] down column [x] [z] ends harmlessly, in water, on a climbable block or at most
 * [maxFall] blocks lower. Another block nothing stands on only stops it at the height it starts from, and not at all
 * where the body falls past it, as past an open trapdoor.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Terrain.catchesFall(x: Int, height: Double, z: Int, maxFall: Int): Boolean {
    val top = Mth.floor(height)
    for (y in top downTo maxOf(top - maxFall - 1, minY)) {
        val stand = standHeight(x, y, z)
        return when {
            isWater(x, y, z) -> true
            !stand.isNaN() -> height - stand <= maxFall
            !isKnown(x, y, z) || isHazard(x, y, z) -> false
            isClimbable(x, y, z) -> true
            !isPassable(x, y, z) && shape(x, y, z).toAabbs().any { it.overlapsFootprint(width / 2.0) } -> y == top
            else -> continue
        }
    }
    return false
}

private fun touchesColumn(x: Int, y: Int, z: Int, broken: List<BlockPos>): Boolean {
    for (i in broken.indices) {
        val pos = broken[i]
        if (abs(pos.x - x) <= 1 && abs(pos.z - z) <= 1 && pos.y in (y - 1)..(y + 2)) {
            return true
        }
    }
    return false
}

/**
 * Height the feet of a body [bodyHeight] tall rest at when standing in block [x] [y] [z], uncached; NaN when
 * nothing carries it there or it does not fit.
 *
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L343-L356)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Terrain.computeStandHeight(
    x: Int,
    y: Int,
    z: Int,
    bodyHeight: Double,
    broken: List<BlockPos> = emptyList(),
): Double {
    if (y > maxY || !isKnown(x, y, z) || !isKnown(x, y - 1, z)) {
        return Double.NaN
    }
    val below = shapeIfIntact(x, y - 1, z, broken) ?: return Double.NaN
    val at = shapeIfIntact(x, y, z, broken) ?: return Double.NaN
    if (at === FULL || below.isEmpty && at.isEmpty) {
        return Double.NaN
    }
    val top = if (below === FULL && at.isEmpty) y.toDouble() else partialTop(below, at, y, width / 2.0)
    return if (top.isNaN() || !isClear(box(x + 0.5, top, z + 0.5, bodyHeight), broken)) Double.NaN else top
}

/**
 * @agent gemini-4-neon
 */
private fun Terrain.shapeIfIntact(x: Int, y: Int, z: Int, broken: List<BlockPos>): VoxelShape? {
    if (broken.isNotEmpty() && containsPos(broken, x, y, z)) {
        return Shapes.empty()
    }
    return if (isHazard(x, y, z)) null else shape(x, y, z)
}

/**
 * Whether the block at the feet [x] [y] [z] carries them on its own floor inside walls higher than a step, as a
 * composter or a cauldron does: the way out takes a jump, and a walk that ends in one stays there.
 *
 * @agent claude-opus-5-5
 */
internal fun Terrain.isBowl(x: Int, y: Int, z: Int): Boolean {
    val at = shape(x, y, z)
    if (at.isEmpty || at === FULL) {
        return false
    }
    val top = standHeight(x, y, z)
    return top > y && at.toAabbs().any { y + it.maxY > top + Terrain.STEP_HEIGHT }
}

/**
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L358-L382)
 *
 * @agent claude-opus-5-5
 */
private fun partialTop(below: VoxelShape, at: VoxelShape, y: Int, halfWidth: Double): Double {
    var top = Double.NaN
    for (box in below.toAabbs()) {
        val boxTop = y - 1 + box.maxY
        if (box.overlapsFootprint(halfWidth) && boxTop >= y && boxTop < y + 1 && !(boxTop <= top)) {
            top = boxTop
        }
    }

    for (box in at.toAabbs()) {
        if (!box.overlapsFootprint(halfWidth)) {
            continue
        }

        val boxTop = y + box.maxY
        if (boxTop >= y + 1) {
            return Double.NaN
        }
        if (!(boxTop <= top)) {
            top = boxTop
        }
    }

    return top
}

/**
 * From LiquidBounce: [Terrain.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/Terrain.kt#L384-L385)
 *
 * @agent claude-opus-5-5
 */
private fun AABB.overlapsFootprint(halfWidth: Double) =
    minX < 0.5 + halfWidth && maxX > 0.5 - halfWidth && minZ < 0.5 + halfWidth && maxZ > 0.5 - halfWidth
