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

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.isBubbleColumnBlock
import net.ccbluex.agent.world.block.Fluids
import net.ccbluex.agent.world.block.Shapes
import kotlin.math.sqrt

/**
 * Caches headroom and checks whether a hop arc between two [Spot]s clears blocks along its flight corridor.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Clearance(
    private val terrain: Terrain,
    private val maxRise: Double,
    private val canClimb: Boolean,
    private val canSwim: Boolean,
    private val ground: Ground?,
) {

    class Offset(val x: Int, val z: Int) {
        val distance = sqrt((x * x + z * z).toDouble())
        val sideX = z / distance * SIDE
        val sideZ = -x / distance * SIDE
    }

    private val clearSections = Long2ObjectOpenHashMap<DoubleArray>()
    private val bounceSections = Long2ObjectOpenHashMap<LongArray>()

    /**
     * Visits every bounce block horizontally within [LONGEST_HOP] and between [maxRiseInt] + 1 and [MAX_BOUNCE_RISE]
     * blocks below ([x], [y], [z]).
     *
     * @agent gemini-4-neon
     */
    inline fun forEachBounceBelow(x: Int, y: Int, z: Int, maxRiseInt: Int, action: (Int, Int, Int) -> Unit) {
        val minSx = (x - BOUNCE_HORIZ) shr 3
        val maxSx = (x + BOUNCE_HORIZ) shr 3
        val minSy = (y - MAX_BOUNCE_RISE - 1) shr 3
        val maxSy = (y - maxRiseInt - 1) shr 3
        val minSz = (z - BOUNCE_HORIZ) shr 3
        val maxSz = (z + BOUNCE_HORIZ) shr 3
        for (sx in minSx..maxSx) {
            for (sy in minSy..maxSy) {
                for (sz in minSz..maxSz) {
                    val bounces = bouncesInSection(sx, sy, sz)
                    if (bounces.isNotEmpty()) visitBounceSection(bounces, x, z, action)
                }
            }
        }
    }

    internal inline fun visitBounceSection(bounces: LongArray, x: Int, z: Int, action: (Int, Int, Int) -> Unit) {
        val maxDistSqr = (LONGEST_HOP * LONGEST_HOP).toInt()
        for (i in bounces.indices) {
            val pos = bounces[i]
            val bx = BlockPos.getX(pos)
            val bz = BlockPos.getZ(pos)
            val dx = x - bx
            val dz = z - bz
            val distSqr = dx * dx + dz * dz
            if (distSqr in 1..maxDistSqr) {
                action(bx, BlockPos.getY(pos), bz)
            }
        }
    }

    /**
     * Packed block coordinates of bounce blocks inside 8x8x8 section ([sx], [sy], [sz]).
     *
     * @agent gemini-4-neon
     */
    internal fun bouncesInSection(sx: Int, sy: Int, sz: Int): LongArray {
        val key = BlockPos.asLong(sx, sy, sz)
        bounceSections.get(key)?.let { return it }
        val result = scanBounceSection(sx shl 3, sy shl 3, sz shl 3)
        bounceSections.put(key, result)
        return result
    }

    private fun scanBounceSection(baseX: Int, baseY: Int, baseZ: Int): LongArray {
        var found: LongArrayList? = null
        for (x in baseX until baseX + 8) {
            for (y in baseY until baseY + 8) {
                for (z in baseZ until baseZ + 8) {
                    if (!terrain.isKnown(x, y, z)) continue
                    val block = terrain.level.getBlockState(BlockPos(x, y, z)).block
                    if (block.bounceRestitution > 0f || (canSwim && isBubbleColumnBlock(block))) {
                        val list = found ?: LongArrayList().also { found = it }
                        list.add(BlockPos.asLong(x, y, z))
                    }
                }
            }
        }
        return found?.toLongArray() ?: EMPTY_LONGS
    }

    /**
     * How far it is from [head] up to the next block over [x] [y] [z].
     */
    fun room(x: Int, y: Int, z: Int, head: Double): Double {
        for (above in y + 1..Mth.floor(head + maxRise)) {
            val shape = terrain.shape(x, above, z)
            val room = above + shape.min(Direction.Axis.Y) - head
            if (!shape.isEmpty && room > -Shapes.EPSILON) {
                return maxOf(room, 0.0)
            }
        }
        return Flights.OPEN
    }

    /**
     * Whether a hop from one spot to the other may get past what is in its way: a line, or an arc over it, that bends
     * to the side as a flight can. Down the line drops as a player falls, so it clears the edge it leaves.
     */
    fun canReach(from: Spot, to: Spot, offset: Offset, dropLimit: Double): Boolean {
        val rise = to.top - from.top
        val maxFromRise = if (from.bounce > 0f || from.isBubbleUp) MAX_BOUNCE_RISE.toDouble() else maxRise
        if (rise > maxFromRise || rise < -dropLimit) return false
        val allowWater = canSwim && (from.isWater || to.isWater)
        val samples = Mth.ceil(offset.distance * 2.0)
        var open = ALL_SIDES
        for (sample in 1 until samples) {
            val along = (sample + PAST_BORDER) / samples
            val x = from.centerX + offset.x * along
            val y = from.top + rise * (if (rise < 0.0) along * along else along) + CLEARANCE
            val z = from.centerZ + offset.z * along
            val arc = y + ARC * along * (1.0 - along)
            val allowed = (open or (open shl 1) or (open shr 1)) and ALL_SIDES
            open = openSides(
                allowed = allowed, x = x, y = y, arc = arc, z = z, offset = offset, allowWater = allowWater,
            )
            if (open == 0) return false
        }
        return open != 0
    }

    private fun openSides(
        allowed: Int,
        x: Double,
        y: Double,
        arc: Double,
        z: Double,
        offset: Offset,
        allowWater: Boolean,
    ): Int {
        var next = 0
        for (bit in 0 until SIDE_COUNT) {
            val mask = 1 shl bit
            if ((allowed and mask) == 0) continue
            val side = bit - HALF_SIDES
            val sideX = x + offset.sideX * side
            val sideZ = z + offset.sideZ * side
            if (isOpen(sideX, y, sideZ, allowWater) || isOpen(sideX, arc, sideZ, allowWater)) next = next or mask
        }
        return next
    }

    /**
     * Whether a player with its feet at [y] fits, above what is lower in that block.
     */
    private fun isOpen(x: Double, y: Double, z: Double, allowWater: Boolean): Boolean {
        val fx = Mth.floor(x)
        val fy = Mth.floor(y)
        val fz = Mth.floor(z)
        val isClear = clearHeight(fx, fy, fz) <= y || allowWater && waterClearHeight(fx, fy, fz) <= y
        return isClear && ground?.isBelow(x, y, z) != false
    }

    private fun waterClearHeight(fx: Int, fy: Int, fz: Int): Double {
        val state = terrain.state(fx, fy, fz)
        val fluidOk = state.fluidState.isEmpty || state.fluidState.type.isSame(Fluids.WATER)
        val headOk = terrain.isPassable(fx, fy + 1, fz)
        return if (fluidOk && (canClimb || !terrain.isClimbable(fx, fy, fz)) && headOk) {
            fy + terrain.shape(fx, fy, fz).max(Direction.Axis.Y)
        } else {
            Double.POSITIVE_INFINITY
        }
    }

    private fun clearHeight(fx: Int, fy: Int, fz: Int): Double {
        val key = BlockPos.asLong(fx shr 3, fy shr 3, fz shr 3)
        val section = clearSections.get(key) ?: DoubleArray(512) { Double.NaN }.also { clearSections.put(key, it) }
        val index = (fx and 7 shl 6) or (fz and 7 shl 3) or (fy and 7)
        val cached = section[index]
        if (!cached.isNaN()) return cached
        val computed = if (isAirLike(fx, fy, fz) && terrain.isPassable(fx, fy + 1, fz)) {
            fy + terrain.shape(fx, fy, fz).max(Direction.Axis.Y)
        } else {
            Double.POSITIVE_INFINITY
        }
        section[index] = computed
        return computed
    }

    /**
     * Whether a player with its feet in the block moves without unhandled fluid or climbable effects.
     */
    private fun isAirLike(x: Int, y: Int, z: Int): Boolean =
        terrain.state(x, y, z).fluidState.isEmpty && (canClimb || !terrain.isClimbable(x, y, z))

    companion object {
        const val LONGEST_HOP = 9.2
        const val CUSHION_DROP_REACH = 12.0
        const val MAX_BOUNCE_RISE = 8
        const val BOUNCE_HORIZ = 9
        private const val CLEARANCE = 0.7
        private const val ARC = 2.4

        /**
         * How many times [SIDE] blocks beside the line between two spots a hop from one to the other may be.
         */
        private const val HALF_SIDES = 3
        private const val SIDE_COUNT = HALF_SIDES * 2 + 1
        private const val ALL_SIDES = (1 shl SIDE_COUNT) - 1
        private const val SIDE = 0.21

        /**
         * Puts a point right on the border of two blocks into the further one, whichever way the hop goes.
         */
        private const val PAST_BORDER = 1.0E-6

        private val EMPTY_LONGS = LongArray(0)

        val OFFSETS = buildList {
            for (x in -9..9) for (z in -9..9) add(Offset(x, z))
            removeIf { it.distance == 0.0 || it.distance > LONGEST_HOP }
            sortBy(Offset::distance)
        }

        val DEEP_OFFSETS = buildList {
            for (x in -12..12) for (z in -12..12) add(Offset(x, z))
            removeIf { it.distance == 0.0 || it.distance > CUSHION_DROP_REACH }
            sortBy(Offset::distance)
        }
    }
}
