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

package net.ccbluex.agent.world.block

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.TagKey
import kotlin.math.abs

/**
 * Boxes relative to a block's corner, six numbers each: minimum x, y, z, then maximum x, y, z. Shapes are compared by
 * their boxes; [Shapes.block] and [Shapes.empty] are single instances the adapters reuse, so `===` finds them.
 *
 * @agent claude-opus-5-5
 */
public class VoxelShape(private val boxes: DoubleArray) {

    init {
        require(boxes.size % BOX == 0) { "A shape needs six numbers per box" }
    }

    public val isEmpty: Boolean get() = boxes.isEmpty()

    public val boxCount: Int get() = boxes.size / BOX

    private val aabbs: List<AABB> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        List(boxCount) {
            val o = it * BOX
            AABB(boxes[o], boxes[o + 1], boxes[o + 2], boxes[o + 3], boxes[o + 4], boxes[o + 5])
        }
    }

    public fun toAabbs(): List<AABB> = aabbs

    /**
     * A copy of the boxes, six numbers each.
     */
    public fun toArray(): DoubleArray = boxes.copyOf()

    /**
     * Whether the shape fills the whole face of its block towards [direction].
     *
     * @agent claude-sonnet-5-5
     * @agent gemini-4-neon
     */
    internal fun coversFace(direction: Direction): Boolean {
        val axis = direction.axis
        val side = if (direction.isPositive) 1.0 else 0.0
        val (u, v) = Direction.Axis.entries.filter { it != axis }
        val touching = toAabbs().filter {
            (if (direction.isPositive) it.max(axis) else it.min(axis)) == side
        }
        fun cuts(a: Direction.Axis) = (touching.flatMap { listOf(it.min(a), it.max(a)) } + listOf(0.0, 1.0))
            .distinct().sorted().zipWithNext { from, to -> (from + to) / 2 }.filter { it in 0.0..1.0 }
        return touching.isNotEmpty() && cuts(u).all { cu ->
            cuts(v).all { cv ->
                touching.any { it.min(u) <= cu && cu <= it.max(u) && it.min(v) <= cv && cv <= it.max(v) }
            }
        }
    }

    public fun min(axis: Direction.Axis): Double {
        if (isEmpty) return Double.POSITIVE_INFINITY
        var min = Double.POSITIVE_INFINITY
        for (o in boxes.indices step BOX) min = minOf(min, boxes[o + axis.ordinal])
        return min
    }

    public fun max(axis: Direction.Axis): Double {
        if (isEmpty) return Double.NEGATIVE_INFINITY
        var max = Double.NEGATIVE_INFINITY
        for (o in boxes.indices step BOX) max = maxOf(max, boxes[o + AXES + axis.ordinal])
        return max
    }

    public fun bounds(): AABB {
        if (isEmpty) throw UnsupportedOperationException("No bounds for empty shape.")
        return AABB(
            min(Direction.Axis.X), min(Direction.Axis.Y), min(Direction.Axis.Z),
            max(Direction.Axis.X), max(Direction.Axis.Y), max(Direction.Axis.Z),
        )
    }

    public fun move(x: Double, y: Double, z: Double): VoxelShape {
        if (isEmpty) return this
        val moved = boxes.copyOf()
        for (o in moved.indices step BOX) {
            moved[o] += x
            moved[o + 1] += y
            moved[o + 2] += z
            moved[o + 3] += x
            moved[o + 4] += y
            moved[o + 5] += z
        }
        return VoxelShape(moved)
    }

    /**
     * How far [box] moves along [axis] of [distance] before one of these boxes stops it, as the game's shapes do.
     *
     * @agent gemini-4-neon
     */
    public fun collide(axis: Direction.Axis, box: AABB, distance: Double): Double {
        if (isEmpty) return distance
        if (abs(distance) < EPSILON) return 0.0
        val a = axis.ordinal
        val b = (a + 1) % AXES
        val c = (a + 2) % AXES
        val isPositive = distance > 0.0
        var moved = distance
        for (o in boxes.indices step BOX) {
            if (outsideAxis(o, b, box) || outsideAxis(o, c, box)) continue
            val gap = blockingGap(o, axis, box, isPositive) ?: continue
            moved = if (isPositive) minOf(moved, gap) else maxOf(moved, gap)
            if (abs(moved) < EPSILON) return 0.0
        }
        return moved
    }

    private fun outsideAxis(offset: Int, axisIndex: Int, box: AABB): Boolean {
        val axis = Direction.Axis.entries[axisIndex]
        return boxes[offset + AXES + axisIndex] - EPSILON <= box.min(axis) ||
            boxes[offset + axisIndex] + EPSILON >= box.max(axis)
    }

    private fun blockingGap(offset: Int, axis: Direction.Axis, box: AABB, isPositive: Boolean): Double? =
        if (isPositive) {
            val gap = boxes[offset + axis.ordinal] - box.max(axis)
            if (gap > -EPSILON) gap else null
        } else {
            val gap = boxes[offset + AXES + axis.ordinal] - box.min(axis)
            if (gap < EPSILON) gap else null
        }

    override fun equals(other: Any?): Boolean =
        this === other || other is VoxelShape && boxes.contentEquals(other.boxes)

    override fun hashCode(): Int = boxes.contentHashCode()

    override fun toString(): String = "VoxelShape$aabbs"

    internal companion object {
        const val AXES = 3
        const val BOX = 2 * AXES
        const val EPSILON = 1.0E-7
    }
}

/**
 * @agent claude-opus-5-5
 */
public object Shapes {

    public const val EPSILON: Double = 1.0E-7

    private val BLOCK = VoxelShape(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0))
    private val EMPTY = VoxelShape(DoubleArray(0))

    @JvmStatic
    public fun block(): VoxelShape = BLOCK

    @JvmStatic
    public fun empty(): VoxelShape = EMPTY

    @JvmStatic
    public fun box(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double): VoxelShape {
        val isFullMin = minX == 0.0 && minY == 0.0 && minZ == 0.0
        val isFullMax = maxX == 1.0 && maxY == 1.0 && maxZ == 1.0
        return if (isFullMin && isFullMax) BLOCK else VoxelShape(doubleArrayOf(minX, minY, minZ, maxX, maxY, maxZ))
    }

    /**
     * How far [box] moves along [axis] of [distance] through all [shapes].
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    public fun collide(axis: Direction.Axis, box: AABB, shapes: Iterable<VoxelShape>, distance: Double): Double {
        var moved = distance
        for (shape in shapes) {
            if (abs(moved) < VoxelShape.EPSILON) return 0.0
            moved = shape.collide(axis, box, moved)
        }
        return moved
    }
}

/**
 * The kind of a block entity, as far as the agents care.
 *
 * @agent claude-opus-5-5
 */
public enum class BlockEntityType {
    CHEST,

    /**
     * Holds items but is no chest: barrels, hoppers, furnaces, shulker boxes.
     */
    CONTAINER,
    OTHER,
}

/**
 * The block tags the agents read.
 *
 * @agent claude-opus-5-5
 */
public object BlockTags {
    @JvmField
    public val BASE_STONE_NETHER: TagKey<Block> = TagKey.of("base_stone_nether")

    @JvmField
    public val BASE_STONE_OVERWORLD: TagKey<Block> = TagKey.of("base_stone_overworld")

    @JvmField
    public val CLIMBABLE: TagKey<Block> = TagKey.of("climbable")

    @JvmField
    public val IMPERMEABLE: TagKey<Block> = TagKey.of("impermeable")

    @JvmField
    public val LEAVES: TagKey<Block> = TagKey.of("leaves")

    @JvmField
    public val LOGS: TagKey<Block> = TagKey.of("logs")

    @JvmField
    public val ORES: TagKey<Block> = TagKey.of("ores")

    @JvmField
    public val OVERWORLD_NATURAL_LOGS: TagKey<Block> = TagKey.of("overworld_natural_logs")

    @JvmField
    public val PLANKS: TagKey<Block> = TagKey.of("planks")

    @JvmField
    public val RAILS: TagKey<Block> = TagKey.of("rails")

    @JvmField
    public val SAND: TagKey<Block> = TagKey.of("sand")

    @JvmField
    public val SNOW: TagKey<Block> = TagKey.of("snow")

    @JvmField
    public val SUBSTRATE_OVERWORLD: TagKey<Block> = TagKey.of("substrate_overworld")

    @JvmField
    public val SUPPORTS_CROPS: TagKey<Block> = TagKey.of("supports_crops")

    @JvmField
    public val SUPPORTS_NETHER_WART: TagKey<Block> = TagKey.of("supports_nether_wart")

    @JvmField
    public val TURNS_INTO_FARMLAND: TagKey<Block> = TagKey.of("turns_into_farmland")

    @JvmField
    public val WOOL: TagKey<Block> = TagKey.of("wool")
}
