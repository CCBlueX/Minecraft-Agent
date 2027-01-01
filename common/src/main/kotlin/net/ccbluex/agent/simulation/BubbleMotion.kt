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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties

private const val INSIDE_EPS: Double = 1.0E-5f.toDouble()
private const val FAR_LEG_SQR: Double = 0.9999900000002526 * 0.9999900000002526
private const val BUBBLE_INSIDE_UP = 0.06
private const val BUBBLE_INSIDE_MAX = 0.7
private const val BUBBLE_INSIDE_DOWN = 0.03
private const val BUBBLE_INSIDE_MIN = -0.3
private const val BUBBLE_ABOVE_UP = 0.1
private const val BUBBLE_ABOVE_MAX = 1.8
private const val BUBBLE_ABOVE_DOWN = 0.03
private const val BUBBLE_ABOVE_MIN = -0.9
private const val MAX_COLUMN_SCAN = 64
private const val MAX_VISITED_BUBBLES = 32

private val BUBBLE_COLUMN: Block = Block.of("bubble_column")
private val SOUL_SAND: Block = Block.of("soul_sand")

/**
 * Whether [block] is a bubble column block.
 *
 * @agent gemini-4-neon
 */
internal fun isBubbleColumnBlock(block: Block): Boolean = block === BUBBLE_COLUMN

/**
 * Walks the per-axis movement legs of a tick to apply BubbleColumnBlock.entityInside without revisiting blocks,
 * matching Entity.checkInsideBlocks' axisStepOrder and precise-intersection check.
 *
 * @agent gemini-4-neon
 */
private class BubbleSweep(private val motion: PlayerMotion) {
    private val visited = LongArray(MAX_VISITED_BUBBLES)
    private var visitedCount = 0
    private var curX = 0.0
    private var curY = 0.0
    private var curZ = 0.0
    private var moved = false

    fun run(fromX: Double, fromY: Double, fromZ: Double, xFirst: Boolean) {
        curX = fromX
        curY = fromY
        curZ = fromZ
        if (motion.y != curY) stepTo(curX, motion.y, curZ)
        if (xFirst) {
            if (motion.x != curX) stepTo(motion.x, curY, curZ)
            if (motion.z != curZ) stepTo(curX, curY, motion.z)
        } else {
            if (motion.z != curZ) stepTo(curX, curY, motion.z)
            if (motion.x != curX) stepTo(motion.x, curY, curZ)
        }
        if (!moved) visitLeg(motion.x, motion.y, motion.z)
    }

    private fun stepTo(tx: Double, ty: Double, tz: Double) {
        visitLeg(tx, ty, tz)
        curX = tx
        curY = ty
        curZ = tz
        moved = true
    }

    private fun visitLeg(tx: Double, ty: Double, tz: Double) {
        val dx = tx - curX
        val dy = ty - curY
        val dz = tz - curZ
        val isFar = dx * dx + dy * dy + dz * dz > FAR_LEG_SQR
        val target = deflatedBox(tx, ty, tz)
        val loX = Mth.floor(minOf(curX - HALF_WIDTH + INSIDE_EPS, target.minX))
        val hiX = Mth.floor(maxOf(curX + HALF_WIDTH - INSIDE_EPS, target.maxX))
        val loY = Mth.floor(minOf(curY + INSIDE_EPS, target.minY))
        val hiY = Mth.floor(maxOf(curY + motion.bodyHeight - INSIDE_EPS, target.maxY))
        val loZ = Mth.floor(minOf(curZ - HALF_WIDTH + INSIDE_EPS, target.minZ))
        val hiZ = Mth.floor(maxOf(curZ + HALF_WIDTH - INSIDE_EPS, target.maxZ))
        val yRange = if (dy >= 0.0) loY..hiY else hiY downTo loY
        val xRange = if (dx >= 0.0) loX..hiX else hiX downTo loX
        val zRange = if (dz >= 0.0) loZ..hiZ else hiZ downTo loZ
        for (by in yRange) {
            for (bx in xRange) {
                visitRow(bx = bx, by = by, zRange = zRange, target = target, isFar = isFar)
            }
        }
    }

    private fun visitRow(bx: Int, by: Int, zRange: IntProgression, target: AABB, isFar: Boolean) {
        for (bz in zRange) {
            val state = motion.terrain.state(bx, by, bz)
            if (state.block !== BUBBLE_COLUMN) continue
            if (!markVisited(BlockPos.asLong(bx, by, bz))) continue
            val hit = bx < target.maxX && bx + 1 > target.minX &&
                by < target.maxY && by + 1 > target.minY &&
                bz < target.maxZ && bz + 1 > target.minZ
            if (isFar || hit) motion.applyBubbleBlock(bx, by, bz, state)
        }
    }

    private fun deflatedBox(px: Double, py: Double, pz: Double): AABB = AABB(
        minX = px - HALF_WIDTH + INSIDE_EPS,
        minY = py + INSIDE_EPS,
        minZ = pz - HALF_WIDTH + INSIDE_EPS,
        maxX = px + HALF_WIDTH - INSIDE_EPS,
        maxY = py + motion.bodyHeight - INSIDE_EPS,
        maxZ = pz + HALF_WIDTH - INSIDE_EPS,
    )

    private fun markVisited(key: Long): Boolean {
        for (i in 0 until visitedCount) if (visited[i] == key) return false
        if (visitedCount < visited.size) visited[visitedCount++] = key
        return true
    }
}

/**
 * Applies BubbleColumnBlock.entityInside along the per-axis movement legs from ([fromX], [fromY], [fromZ]) to the
 * current position.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.applyBubbleColumn(fromX: Double, fromY: Double, fromZ: Double, xFirst: Boolean) {
    BubbleSweep(this).run(fromX, fromY, fromZ, xFirst)
}

/**
 * @agent gemini-4-neon
 */
private fun PlayerMotion.applyBubbleBlock(bx: Int, by: Int, bz: Int, state: BlockState) {
    val dragDown = terrain.isBubbleColumnDragDown(bx, by, bz, state)
    val above = terrain.state(bx, by + 1, bz)
    val nothingAbove = terrain.shape(bx, by + 1, bz).isEmpty && above.fluidState.isEmpty
    if (nothingAbove) {
        deltaY = if (dragDown) {
            maxOf(BUBBLE_ABOVE_MIN, deltaY - BUBBLE_ABOVE_DOWN)
        } else {
            minOf(BUBBLE_ABOVE_MAX, deltaY + BUBBLE_ABOVE_UP)
        }
    } else {
        deltaY = if (dragDown) {
            maxOf(BUBBLE_INSIDE_MIN, deltaY - BUBBLE_INSIDE_DOWN)
        } else {
            minOf(BUBBLE_INSIDE_MAX, deltaY + BUBBLE_INSIDE_UP)
        }
        peakY = y
    }
}

/**
 * Determines whether the bubble column at ([x], [y], [z]) drags downward (magma) rather than pushing upward
 * (soul sand).
 *
 * @agent gemini-4-neon
 */
internal fun BlockGrid.isBubbleColumnDragDown(x: Int, y: Int, z: Int, state: BlockState): Boolean {
    state.getOptionalValue(BlockStateProperties.DRAG)?.let { return it }
    var cy = y - 1
    var drag = true
    for (i in 0 until MAX_COLUMN_SCAN) {
        val below = state(x, cy, z).block
        if (below !== BUBBLE_COLUMN) {
            drag = below !== SOUL_SAND
            break
        }
        cy--
    }
    return drag
}
