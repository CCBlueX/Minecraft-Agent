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

import it.unimi.dsi.fastutil.floats.FloatArraySet
import it.unimi.dsi.fastutil.floats.FloatArrays
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.world.block.Shapes.EPSILON
import kotlin.math.abs

/**
 * Moves a box through the blocks of [terrain] as Entity.collide does, without allocating for every block. Boxes are
 * kept in flat arrays, six coordinates each: minimum x, y, z, then maximum x, y, z. Not thread-safe.
 *
 * From LiquidBounce: [BlockColliders.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/terrain/BlockColliders.kt#L36-L199)
 *
 * @agent claude-fable-5-2
 */
internal class BlockColliders(private val terrain: BlockGrid) {

    private val blocks = BlockMap<DoubleArray>()
    private val surroundings = BlockMap<Surroundings>()
    private var lastAroundKey = Long.MIN_VALUE
    private var lastAround: Surroundings? = null
    private var prevAroundKey = Long.MIN_VALUE
    private var prevAround: Surroundings? = null
    private var cachedGeneration = terrain.generation
    private var colliders = DoubleArray(BOX * INITIAL_COLLIDERS)
    private var count = 0
    internal val moving = DoubleArray(BOX)

    var movedX: Double = 0.0
        internal set
    var movedY: Double = 0.0
        internal set
    var movedZ: Double = 0.0
        internal set
    val isEmpty: Boolean get() = count == 0

    fun intersects(x: Int, y: Int, z: Int, box: AABB): Boolean {
        setProbe(minX = box.minX, minY = box.minY, minZ = box.minZ, maxX = box.maxX, maxY = box.maxY, maxZ = box.maxZ)
        return intersectsProbe(x, y, z)
    }

    /**
     * Sets the reusable probe box for [intersectsProbe].
     *
     * @agent gemini-4-neon
     */
    fun setProbe(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double) {
        moving[X] = minX
        moving[Y] = minY
        moving[Z] = minZ
        moving[AXES + X] = maxX
        moving[AXES + Y] = maxY
        moving[AXES + Z] = maxZ
    }

    /**
     * Whether any collision box of the block at [x] [y] [z] overlaps the probe set by [setProbe].
     *
     * @agent gemini-4-neon
     */
    fun intersectsProbe(x: Int, y: Int, z: Int): Boolean {
        val block = boxes(x, y, z)
        for (offset in block.indices step BOX) {
            val alongX = block[offset + X] < moving[AXES + X] && block[offset + AXES + X] > moving[X]
            val alongY = block[offset + Y] < moving[AXES + Y] && block[offset + AXES + Y] > moving[Y]
            val alongZ = block[offset + Z] < moving[AXES + Z] && block[offset + AXES + Z] > moving[Z]
            if (alongX && alongY && alongZ) return true
        }
        return false
    }

    /**
     * How far a box [halfWidth] around [x] [z] could still move, the shorter way, and stay over the block.
     */
    fun footing(blockX: Int, blockY: Int, blockZ: Int, x: Double, z: Double, halfWidth: Double): Double {
        val block = boxes(blockX, blockY, blockZ)
        var best = 0.0
        for (offset in block.indices step BOX) {
            val alongX = minOf(x + halfWidth - block[offset + X], block[offset + AXES + X] - (x - halfWidth))
            val alongZ = minOf(z + halfWidth - block[offset + Z], block[offset + AXES + Z] - (z - halfWidth))
            best = maxOf(best, minOf(alongX, alongZ))
        }
        return best
    }

    /**
     * Takes the blocks in the region from [minX] [minY] [minZ] to [maxX] [maxY] [maxZ] as the ones [collide] and
     * [stepHeights] look at.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    @Suppress("LongParameterList")
    fun collect(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double) {
        count = 0
        val firstX = Mth.floor(minX - EPSILON)
        val firstY = Mth.floor(minY - EPSILON)
        val firstZ = Mth.floor(minZ - EPSILON)
        val alongX = Mth.floor(maxX + EPSILON) - firstX
        val alongY = Mth.floor(maxY + EPSILON) - firstY
        val alongZ = Mth.floor(maxZ + EPSILON) - firstZ
        if (alongX < Surroundings.WIDTH && alongY < Surroundings.HEIGHT && alongZ < Surroundings.WIDTH) {
            around(firstX, firstY, firstZ).forEachSolid(alongX, alongY, alongZ) { x, y, z ->
                add(boxes(firstX + x, firstY + y, firstZ + z))
            }
            return
        }
        for (x in firstX..firstX + alongX) {
            for (z in firstZ..firstZ + alongZ) {
                for (y in firstY - 1..firstY + alongY) {
                    add(boxes(x, y, z))
                }
            }
        }
    }

    /**
     * Collects all boxes indexed by [active] relative to ([firstX], [firstY], [firstZ]).
     *
     * @agent gemini-4-neon
     */
    fun collectBits(around: Surroundings, active: Long, firstX: Int, firstY: Int, firstZ: Int) {
        count = 0
        around.forEachBit(active) { bx, by, bz -> add(boxes(firstX + bx, firstY + by, firstZ + bz)) }
    }

    /**
     * Goes over the blocks that may reach into the given bounds, which are not wider than a player, passing whether the
     * whole queried box contains only full unit cubes.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    inline fun forEachIn(
        minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double,
        action: (x: Int, y: Int, z: Int, fullCube: Boolean) -> Unit,
    ) {
        val firstX = Mth.floor(minX)
        val firstY = Mth.floor(minY)
        val firstZ = Mth.floor(minZ)
        val around = around(firstX, firstY, firstZ)
        val mask = around.subMask(Mth.floor(maxX) - firstX, Mth.floor(maxY) - firstY, Mth.floor(maxZ) - firstZ)
        val active = around.solid and mask
        if (active == 0L) return
        val fullCubes = (around.nonCube and mask) == 0L
        around.forEachBit(active) { x, y, z -> action(firstX + x, firstY + y, firstZ + z, fullCubes) }
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun around(x: Int, y: Int, z: Int): Surroundings {
        clearOutdated()
        val key = BlockPos.asLong(x, y, z)
        lastAround?.takeIf { key == lastAroundKey }?.let { return it }
        prevAround?.takeIf { key == prevAroundKey }?.let {
            prevAroundKey = lastAroundKey
            prevAround = lastAround
            lastAroundKey = key
            lastAround = it
            return it
        }
        val result = surroundings[x, y, z]
            ?: Surroundings.of(terrain, x, y, z, ::boxes).also { surroundings[x, y, z] = it }
        prevAroundKey = lastAroundKey
        prevAround = lastAround
        lastAroundKey = key
        lastAround = result
        return result
    }

    /**
     * Shapes.collide: how far the box from [minX] [minY] [minZ] to [maxX] [maxY] [maxZ] gets of the movement, axis by
     * axis in the order of Direction.axisStepOrder, into [movedX] [movedY] [movedZ].
     *
     * @agent claude-opus-5-5
     */
    @Suppress("LongParameterList")
    fun collide(
        dx: Double, dy: Double, dz: Double,
        minX: Double, minY: Double, minZ: Double,
        maxX: Double, maxY: Double, maxZ: Double,
    ) {
        if (count == 0) {
            movedX = dx
            movedY = dy
            movedZ = dz
            return
        }
        setProbe(minX = minX, minY = minY, minZ = minZ, maxX = maxX, maxY = maxY, maxZ = maxZ)
        movedY = clip(Y, dy)
        if (abs(dx) < abs(dz)) {
            movedZ = clip(Z, dz)
            movedX = clip(X, dx)
        } else {
            movedX = clip(X, dx)
            movedZ = clip(Z, dz)
        }
    }

    /**
     * Takes the blocks [box] touches, as [collect] does for its bounds.
     *
     * @agent claude-sonnet-5-5
     */
    fun collect(box: AABB) = collect(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)

    /**
     * 1.8's AxisAlignedBB offsets: how far [box] gets along [axis] (0 x, 1 y, 2 z) up to [movement] before it touches
     * a collected box, without the modern epsilon.
     */
    fun offset(axis: Int, box: AABB, movement: Double): Double {
        setProbe(minX = box.minX, minY = box.minY, minZ = box.minZ, maxX = box.maxX, maxY = box.maxY, maxZ = box.maxZ)
        val a = (axis + 1) % AXES
        val b = (axis + 2) % AXES
        var moved = movement
        for (offset in 0 until count * BOX step BOX) {
            if (colliders[offset + AXES + a] <= moving[a] || colliders[offset + a] >= moving[AXES + a] ||
                colliders[offset + AXES + b] <= moving[b] || colliders[offset + b] >= moving[AXES + b]
            ) {
                continue
            }
            if (moved > 0.0 && moving[AXES + axis] <= colliders[offset + axis]) {
                moved = minOf(moved, colliders[offset + axis] - moving[AXES + axis])
            } else if (moved < 0.0 && moving[axis] >= colliders[offset + AXES + axis]) {
                moved = maxOf(moved, colliders[offset + AXES + axis] - moving[axis])
            }
        }
        return moved
    }

    /**
     * Entity.collectCandidateStepUpHeights: the heights of the faces up to [maxStep] above [box], but for [skip].
     */
    fun stepHeights(box: AABB, maxStep: Float, skip: Float): FloatArray {
        val candidates = FloatArraySet(4)
        for (offset in 0 until count * BOX step BOX) {
            for (face in Y..AXES + Y step AXES) {
                val relative = (colliders[offset + face] - box.minY).toFloat()
                if (relative >= 0f && relative != skip && relative <= maxStep) {
                    candidates.add(relative)
                }
            }
        }

        val sorted = candidates.toFloatArray()
        FloatArrays.unstableSort(sorted)
        return sorted
    }

    /**
     * VoxelShape.collide: moves the [moving] box along [axis] until a collider stops it; how far it got.
     *
     * @agent gemini-4-neon
     */
    private fun clip(axis: Int, movement: Double): Double {
        if (abs(movement) < EPSILON) return 0.0
        val a = (axis + 1) % AXES
        val b = (axis + 2) % AXES
        val moved = if (movement > 0.0) clipPositive(axis, a, b, movement) else clipNegative(axis, a, b, movement)
        moving[axis] += moved
        moving[AXES + axis] += moved
        return moved
    }

    private fun clipPositive(axis: Int, a: Int, b: Int, movement: Double): Double {
        val minA = moving[a]
        val maxA = moving[AXES + a]
        val minB = moving[b]
        val maxB = moving[AXES + b]
        val maxAxis = moving[AXES + axis]
        val end = count * BOX
        var moved = movement
        var o = 0
        while (o < end) {
            if (overlaps(o, a, minA, maxA) && overlaps(o, b, minB, maxB)) {
                val gap = colliders[o + axis] - maxAxis
                if (gap > -EPSILON && gap < moved) {
                    moved = gap
                    if (moved < EPSILON) return 0.0
                }
            }
            o += BOX
        }
        return moved
    }

    private fun clipNegative(axis: Int, a: Int, b: Int, movement: Double): Double {
        val minA = moving[a]
        val maxA = moving[AXES + a]
        val minB = moving[b]
        val maxB = moving[AXES + b]
        val minAxis = moving[axis]
        val end = count * BOX
        var moved = movement
        var offset = 0
        while (offset < end) {
            if (overlaps(offset, a, minA, maxA) && overlaps(offset, b, minB, maxB)) {
                val gap = colliders[offset + AXES + axis] - minAxis
                if (gap < EPSILON && gap > moved) {
                    moved = gap
                    if (moved > -EPSILON) return 0.0
                }
            }
            offset += BOX
        }
        return moved
    }

    private fun overlaps(offset: Int, axis: Int, min: Double, max: Double) =
        colliders[offset + AXES + axis] - EPSILON > min && colliders[offset + axis] + EPSILON < max

    private fun add(block: DoubleArray) {
        if (block.isEmpty()) return
        val used = count * BOX
        if (used + block.size > colliders.size) {
            colliders = colliders.copyOf(maxOf(colliders.size * 2, used + block.size))
        }
        block.copyInto(colliders, used)
        count += block.size / BOX
    }

    /**
     * The collision boxes of the block at [x] [y] [z] in world coordinates.
     *
     * @agent gemini-4-neon
     */
    private fun boxes(x: Int, y: Int, z: Int): DoubleArray {
        clearOutdated()
        blocks[x, y, z]?.let { return it }
        val local = terrain.shape(x, y, z).toAabbs()
        val block = DoubleArray(local.size * BOX)
        local.forEachIndexed { index, box ->
            val o = index * BOX
            block[o + X] = box.minX + x
            block[o + Y] = box.minY + y
            block[o + Z] = box.minZ + z
            block[o + AXES + X] = box.maxX + x
            block[o + AXES + Y] = box.maxY + y
            block[o + AXES + Z] = box.maxZ + z
        }
        blocks[x, y, z] = block
        return block
    }

    /**
     * @agent gemini-4-neon
     */
    private fun clearOutdated() {
        val currentGeneration = terrain.generation
        if (currentGeneration != cachedGeneration) {
            blocks.clear()
            surroundings.clear()
            lastAround = null
            prevAround = null
            cachedGeneration = currentGeneration
        }
    }

    private companion object {
        const val X = 0
        const val Y = 1
        const val Z = 2
        const val AXES = 3
        const val BOX = 2 * AXES
        const val INITIAL_COLLIDERS = 32
    }
}
