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

import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Shapes.EPSILON
import kotlin.math.abs

/**
 * What matters to a player of the blocks around it, [WIDTH] by [HEIGHT] by [WIDTH] from one on and those below them:
 * which are [solid], which are [nonCube] (shaped or protruding from below), and whether the inner 2x2 footprint is
 * [isPlain] or [hasFluid]. Of the ones below only those taller than a block, such as fences, count as solid.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Surroundings private constructor(
    val solid: Long,
    val nonCube: Long,
    val isPlain: Boolean,
    val hasFluid: Boolean,
) {

    /**
     * The same for a player that reaches over the inner footprint.
     *
     * @agent claude-opus-5-6
     */
    fun unsure(): Surroundings = Surroundings(solid, nonCube, isPlain = false, hasFluid = true)

    /**
     * Bitmask of cells within `0..lastX`, `-1..lastY`, `0..lastZ`.
     */
    fun subMask(lastX: Int, lastY: Int, lastZ: Int): Long {
        val column = (1L shl (lastY + 2)) - 1L
        val slice = when (lastZ) {
            0 -> column
            1 -> column or (column shl LAYERS)
            else -> column or (column shl LAYERS) or (column shl (2 * LAYERS))
        }
        return when (lastX) {
            0 -> slice
            1 -> slice or (slice shl SLICE_BITS)
            else -> slice or (slice shl SLICE_BITS) or (slice shl (2 * SLICE_BITS))
        }
    }

    /**
     * Goes over the solid blocks up to [lastX] [lastY] [lastZ] from the first one, whose y is 0.
     */
    inline fun forEachSolid(lastX: Int, lastY: Int, lastZ: Int, action: (x: Int, y: Int, z: Int) -> Unit) {
        if (solid == 0L) return
        forEachBit(solid and subMask(lastX, lastY, lastZ), action)
    }

    /**
     * Goes over each bit set in [bits], yielding its relative `(x, y, z)` coordinates.
     */
    inline fun forEachBit(bits: Long, action: (x: Int, y: Int, z: Int) -> Unit) {
        var left = bits
        while (left != 0L) {
            val index = left.countTrailingZeroBits()
            left = left and (left - 1L)
            val dx = index / SLICE_BITS
            val rem = index - dx * SLICE_BITS
            action(dx, rem % LAYERS - 1, rem / LAYERS)
        }
    }

    /**
     * Moves the box stored in [out] against full unit cubes represented by [active], writing `(movedX, movedY, movedZ)`
     * back into [out]. Matches [BlockColliders.collide] bit-for-bit when every solid block is a unit cube at `dy >= 0`.
     */
    fun collideCubes(
        out: BlockColliders,
        active: Long,
        firstX: Int,
        firstY: Int,
        firstZ: Int,
        alongPack: Int,
    ) {
        val alongX = alongPack and 15
        val alongY = (alongPack ushr 4) and 15
        val alongZ = (alongPack ushr 8) and 15
        val box = out.moving
        val minX = box[0]
        val minY = box[1]
        val minZ = box[2]
        val maxX = box[3]
        val maxY = box[4]
        val maxZ = box[5]
        val dx = out.movedX
        val dy = out.movedY
        val dz = out.movedZ
        var xMask = axisMask(firstX, alongX, minX, maxX)
        var zMask = axisMask(firstZ, alongZ, minZ, maxZ)
        val movedY = if (abs(dy) < EPSILON) {
            0.0
        } else {
            val yBits = collectYBits(active, xMask, zMask)
            if (yBits == 0) dy else clipLayers(bits = yBits, firstY = firstY, minY = minY, maxY = maxY, dy = dy)
        }
        val yMask = layerMask(firstY = firstY, alongY = alongY, minY = minY + movedY, maxY = maxY + movedY)
        if (yMask == 0L || (active and (yMask * ALL_COLUMNS_MASK)) == 0L) {
            out.movedX = if (abs(dx) < EPSILON) 0.0 else dx
            out.movedY = movedY
            out.movedZ = if (abs(dz) < EPSILON) 0.0 else dz
            return
        }
        val movedX: Double
        val movedZ: Double
        if (abs(dx) < abs(dz)) {
            movedZ = clipZ(active = active, xMask = xMask, yMask = yMask, firstZ = firstZ, alongZ = alongZ, out = out)
            zMask = axisMask(firstZ, alongZ, minZ + movedZ, maxZ + movedZ)
            movedX = clipX(active = active, zMask = zMask, yMask = yMask, firstX = firstX, alongX = alongX, out = out)
        } else {
            movedX = clipX(active = active, zMask = zMask, yMask = yMask, firstX = firstX, alongX = alongX, out = out)
            xMask = axisMask(firstX, alongX, minX + movedX, maxX + movedX)
            movedZ = clipZ(active = active, xMask = xMask, yMask = yMask, firstZ = firstZ, alongZ = alongZ, out = out)
        }
        out.movedX = movedX
        out.movedY = movedY
        out.movedZ = movedZ
    }

    private fun clipX(
        active: Long,
        zMask: Int,
        yMask: Long,
        firstX: Int,
        alongX: Int,
        out: BlockColliders,
    ): Double {
        val dx = out.movedX
        if (abs(dx) < EPSILON) return 0.0
        if (zMask == 0 || yMask == 0L) return dx
        var xBits = 0
        for (bx in 0..alongX) {
            if (columnHitsX(active, bx, zMask, yMask)) xBits = xBits or (1 shl bx)
        }
        return if (xBits == 0) {
            dx
        } else {
            clipHoriz(bits = xBits, base = firstX, min = out.moving[0], max = out.moving[3], movement = dx)
        }
    }

    private fun clipZ(
        active: Long,
        xMask: Int,
        yMask: Long,
        firstZ: Int,
        alongZ: Int,
        out: BlockColliders,
    ): Double {
        val dz = out.movedZ
        if (abs(dz) < EPSILON) return 0.0
        if (xMask == 0 || yMask == 0L) return dz
        var zBits = 0
        for (bz in 0..alongZ) {
            if (columnHitsZ(active, bz, xMask, yMask)) zBits = zBits or (1 shl bz)
        }
        return if (zBits == 0) {
            dz
        } else {
            clipHoriz(bits = zBits, base = firstZ, min = out.moving[2], max = out.moving[5], movement = dz)
        }
    }

    private fun columnHitsX(active: Long, bx: Int, zMask: Int, yMask: Long): Boolean {
        val xShift = bx * SLICE_BITS
        var zm = zMask
        while (zm != 0) {
            val bz = zm.countTrailingZeroBits()
            zm = zm and (zm - 1)
            if (((active ushr (xShift + bz * LAYERS)) and yMask) != 0L) return true
        }
        return false
    }

    private fun columnHitsZ(active: Long, bz: Int, xMask: Int, yMask: Long): Boolean {
        val zShift = bz * LAYERS
        var xm = xMask
        while (xm != 0) {
            val bx = xm.countTrailingZeroBits()
            xm = xm and (xm - 1)
            if (((active ushr (bx * SLICE_BITS + zShift)) and yMask) != 0L) return true
        }
        return false
    }

    private fun collectYBits(active: Long, xMask: Int, zMask: Int): Int {
        if (xMask == 0 || zMask == 0) return 0
        var yBits = 0
        var xm = xMask
        while (xm != 0) {
            val bx = xm.countTrailingZeroBits()
            xm = xm and (xm - 1)
            val xShift = bx * SLICE_BITS
            var zm = zMask
            while (zm != 0) {
                val bz = zm.countTrailingZeroBits()
                zm = zm and (zm - 1)
                yBits = yBits or ((active ushr (xShift + bz * LAYERS)).toInt() and LAYER_MASK)
            }
        }
        return yBits
    }

    private fun axisMask(base: Int, along: Int, min: Double, max: Double): Int {
        var mask = 0
        for (i in 0..along) {
            val c = base + i
            if (c + 1 - EPSILON > min && c + EPSILON < max) mask = mask or (1 shl i)
        }
        return mask
    }

    private fun layerMask(firstY: Int, alongY: Int, minY: Double, maxY: Double): Long {
        var mask = 0L
        for (by in 0..alongY) {
            val c = firstY + by
            if (c + 1 - EPSILON > minY && c + EPSILON < maxY) mask = mask or (1L shl (by + 1))
        }
        return mask
    }

    private fun clipLayers(bits: Int, firstY: Int, minY: Double, maxY: Double, dy: Double): Double =
        if (dy > 0.0) clipPos(bits, firstY - 1, maxY, dy) else clipNeg(bits, firstY, minY, dy)

    private fun clipHoriz(bits: Int, base: Int, min: Double, max: Double, movement: Double): Double =
        if (movement > 0.0) clipPos(bits, base, max, movement) else clipNeg(bits, base + 1, min, movement)

    private fun clipPos(bits: Int, origin: Int, max: Double, movement: Double): Double {
        var moved = movement
        var left = bits
        while (left != 0) {
            val bit = left.countTrailingZeroBits()
            left = left and (left - 1)
            val gap = (origin + bit).toDouble() - max
            if (gap > -EPSILON && gap < moved) {
                moved = gap
                if (moved < EPSILON) return 0.0
            }
        }
        return moved
    }

    private fun clipNeg(bits: Int, origin: Int, min: Double, movement: Double): Double {
        var moved = movement
        var left = bits
        while (left != 0) {
            val bit = left.countTrailingZeroBits()
            left = left and (left - 1)
            val gap = (origin + bit).toDouble() - min
            if (gap < EPSILON && gap > moved) {
                moved = gap
                if (moved > -EPSILON) return 0.0
            }
        }
        return moved
    }

    companion object {
        const val WIDTH = 3
        const val HEIGHT = 5
        const val LAYERS = HEIGHT + 1
        private const val SLICE_BITS = WIDTH * LAYERS
        private const val LAYER_MASK = (1 shl LAYERS) - 1
        private const val ALL_COLUMNS_MASK = 0x0001041041041041L

        /**
         * The surroundings from [x] [y] [z] on, where [boxes] gives six coordinates for each collision box.
         */
        fun of(grid: BlockGrid, x: Int, y: Int, z: Int, boxes: (x: Int, y: Int, z: Int) -> DoubleArray): Surroundings {
            var solid = 0L
            var nonCube = 0L
            var isPlain = true
            var hasFluid = false
            for (index in 0 until WIDTH * WIDTH * LAYERS) {
                val dx = index / SLICE_BITS
                val rem = index - dx * SLICE_BITS
                val dz = rem / LAYERS
                val blockX = x + dx
                val blockY = y + rem % LAYERS - 1
                val blockZ = z + dz
                val block = boxes(blockX, blockY, blockZ)
                if (hasSolidAbove(block, blockY, y)) {
                    val bit = 1L shl index
                    solid = solid or bit
                    if (blockY < y || !isUnitCube(block, blockX, blockY, blockZ)) nonCube = nonCube or bit
                }
                if (dx < 2 && dz < 2) {
                    val state = grid.state(blockX, blockY, blockZ)
                    val emptyFluid = state.fluidState.isEmpty
                    hasFluid = hasFluid || !emptyFluid || isBubbleColumnBlock(state.block)
                    isPlain = isPlain && emptyFluid && isPlain(state.block)
                }
            }
            return Surroundings(solid, nonCube, isPlain, hasFluid)
        }

        private fun hasSolidAbove(block: DoubleArray, blockY: Int, baseY: Int): Boolean =
            block.isNotEmpty() && (blockY >= baseY || block.indices.any { it % 6 == 4 && block[it] > baseY })

        private fun isUnitCube(block: DoubleArray, x: Int, y: Int, z: Int): Boolean =
            block.size == 6 &&
                block[0] == x.toDouble() &&
                block[1] == y.toDouble() &&
                block[2] == z.toDouble() &&
                block[3] == (x + 1).toDouble() &&
                block[4] == (y + 1).toDouble() &&
                block[5] == (z + 1).toDouble()

        private fun isPlain(block: Block) = block.friction == Block.DEFAULT_FRICTION && block.speedFactor == 1f &&
            block.jumpFactor == 1f && block.bounceRestitution == 0f && block.fallDistanceReduction == 0f &&
            block !== Blocks.MAGMA_BLOCK && !block.`is`(BlockTags.CLIMBABLE) && !block.`is`(BlockKind.TRAPDOOR)
    }
}
