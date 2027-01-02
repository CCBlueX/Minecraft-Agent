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

package net.ccbluex.agent.prediction

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Entity.Companion.DEFAULT_BB_HEIGHT
import net.ccbluex.agent.world.entity.Entity.Companion.DEFAULT_BB_WIDTH
import kotlin.math.abs

/**
 * From LiquidBounce: [AutoBowTerrainQuery.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowTerrainQuery.kt#L31-L167)
 */
internal class Ground(private val level: Level, private val player: Entity?) {

    private val shapes = Long2ObjectOpenHashMap<VoxelShape>()
    private val halfWidth = (player?.bbWidth ?: DEFAULT_BB_WIDTH) / 2.0 - 0.005
    private val height = (player?.bbHeight ?: DEFAULT_BB_HEIGHT) - 0.02

    /**
     * @agent claude-opus-5-6
     */
    fun collides(x: Double, y: Double, z: Double): Boolean = isInBlock(
        AABB(x - halfWidth, y + 0.01, z - halfWidth, x + halfWidth, y + height, z + halfWidth),
    )

    /**
     * @agent claude-opus-5-6
     */
    fun isGrounded(pos: Vec3): Boolean {
        val reach = halfWidth + 0.01
        return isInBlock(AABB(pos.x - reach, pos.y - 0.05, pos.z - reach, pos.x + reach, pos.y + 0.01, pos.z + reach))
    }

    /**
     * @agent claude-opus-5-6
     */
    fun floorBelow(x: Double, y: Double, z: Double, maxDrop: Double, maxRise: Double): Double? {
        var highest = Double.NEGATIVE_INFINITY
        for (blockX in Mth.floor(x - halfWidth)..Mth.floor(x + halfWidth)) {
            for (blockZ in Mth.floor(z - halfWidth)..Mth.floor(z + halfWidth)) {
                highest = maxOf(highest, columnTop(blockX, blockZ, lowest = y - maxDrop, highest = y + maxRise))
            }
        }
        return highest.takeIf { it.isFinite() }
    }

    fun floorAround(x: Double, y: Double, z: Double, maxDrop: Double, maxRise: Double): Vec3? {
        var best: Vec3? = null
        var bestDistanceSqr = Double.POSITIVE_INFINITY
        for ((dx, dz) in STEPS) {
            val floor = floorBelow(x = x + dx, y = y, z = z + dz, maxDrop = maxDrop, maxRise = maxRise) ?: continue
            if (collides(x + dx, floor, z + dz)) {
                continue
            }
            val distanceSqr = dx * dx + dz * dz
            val height = best?.y ?: Double.NEGATIVE_INFINITY
            if (floor > height + 0.1 || abs(floor - height) <= 0.1 && distanceSqr < bestDistanceSqr) {
                best = Vec3(x + dx, floor, z + dz)
                bestDistanceSqr = distanceSqr
            }
        }
        return best?.let { Vec3(x + 0.25 * (it.x - x), it.y, z + 0.25 * (it.z - z)) }
    }

    private fun columnTop(x: Int, z: Int, lowest: Double, highest: Double): Double {
        for (y in Mth.floor(highest) downTo Mth.floor(lowest)) {
            val shape = shape(x, y, z)
            if (shape.isEmpty) {
                continue
            }
            val top = y + shape.max(Direction.Axis.Y)
            if (top <= highest) {
                return top
            }
        }
        return Double.NEGATIVE_INFINITY
    }

    private fun isInBlock(box: AABB): Boolean = hasShapeIn(box) && !level.noBlockCollision(player, box)

    private fun hasShapeIn(box: AABB): Boolean = BlockPos.betweenClosed(
        BlockPos.containing(box.minX, box.minY - 1.0, box.minZ),
        BlockPos.containing(box.maxX, box.maxY, box.maxZ),
    ).any { pos -> shape(pos.x, pos.y, pos.z).toAabbs().any { it.move(pos).intersects(box) } }

    private fun shape(x: Int, y: Int, z: Int): VoxelShape {
        val key = BlockPos.asLong(x, y, z)
        shapes.get(key)?.let { return it }
        val pos = BlockPos(x, y, z)
        return level.getBlockState(pos).getCollisionShape(level, pos).also { shapes.put(key, it) }
    }

    private companion object {
        val STEPS = listOf(
            0.55 to 0.0, -0.55 to 0.0, 0.0 to 0.55, 0.0 to -0.55,
            0.55 to 0.55, 0.55 to -0.55, -0.55 to 0.55, -0.55 to -0.55,
        )
    }
}
