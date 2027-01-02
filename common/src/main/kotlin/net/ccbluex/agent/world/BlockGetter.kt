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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.FluidState
import net.ccbluex.agent.world.block.Fluids
import net.ccbluex.agent.world.block.Shapes
import net.ccbluex.agent.world.entity.Entity
import kotlin.math.floor
import kotlin.math.sign

/**
 * Blocks by position: a live level, or a copy a background search reads.
 *
 * @agent claude-opus-5-5
 */
public interface BlockGetter {

    public fun getBlockState(pos: BlockPos): BlockState

    public fun getFluidState(pos: BlockPos): FluidState = getBlockState(pos).fluidState

    /**
     * The kind of block entity at [pos]; null where there is none or it is not known.
     */
    public fun getBlockEntity(pos: BlockPos): BlockEntityType? = null

    public val minY: Int

    public val height: Int

    public val maxY: Int
        get() = minY + height - 1

    /**
     * The first block the ray of [context] hits, as the game traces it; a miss at its end otherwise.
     */
    public fun clip(context: ClipContext): BlockHitResult = traverse(context)

    public companion object {
        /**
         * The game's block walk along a ray, for adapters without one of their own.
         *
         * @agent gemini-4-neon
         */
        @JvmStatic
        public fun BlockGetter.traverse(context: ClipContext): BlockHitResult {
            val from = context.from
            val to = context.to
            if (from == to) return miss(context)
            val toX = Mth.lerp(-EPSILON, to.x, from.x)
            val toY = Mth.lerp(-EPSILON, to.y, from.y)
            val toZ = Mth.lerp(-EPSILON, to.z, from.z)
            val fromX = Mth.lerp(-EPSILON, from.x, to.x)
            val fromY = Mth.lerp(-EPSILON, from.y, to.y)
            val fromZ = Mth.lerp(-EPSILON, from.z, to.z)
            var x = Mth.floor(fromX)
            var y = Mth.floor(fromY)
            var z = Mth.floor(fromZ)
            val pos = BlockPos.MutableBlockPos(x, y, z)
            hit(context, pos)?.let { return it }
            val signX = sign(toX - fromX).toInt()
            val signY = sign(toY - fromY).toInt()
            val signZ = sign(toZ - fromZ).toInt()
            val stepX = stepInterval(signX, toX - fromX)
            val stepY = stepInterval(signY, toY - fromY)
            val stepZ = stepInterval(signZ, toZ - fromZ)
            var tX = initialT(stepX, signX, fromX)
            var tY = initialT(stepY, signY, fromY)
            var tZ = initialT(stepZ, signZ, fromZ)
            while (tX <= 1.0 || tY <= 1.0 || tZ <= 1.0) {
                when (minAxis(tX, tY, tZ)) {
                    Direction.Axis.X -> {
                        x += signX
                        tX += stepX
                    }
                    Direction.Axis.Y -> {
                        y += signY
                        tY += stepY
                    }
                    Direction.Axis.Z -> {
                        z += signZ
                        tZ += stepZ
                    }
                }
                hit(context, pos.set(x, y, z))?.let { return it }
            }
            return miss(context)
        }

        private fun stepInterval(sign: Int, delta: Double): Double =
            if (sign == 0) Double.MAX_VALUE else sign / delta

        private fun initialT(step: Double, sign: Int, start: Double): Double =
            step * if (sign > 0) 1.0 - frac(start) else frac(start)

        private fun minAxis(tX: Double, tY: Double, tZ: Double): Direction.Axis = when {
            tX < tY && tX < tZ -> Direction.Axis.X
            tY < tZ -> Direction.Axis.Y
            else -> Direction.Axis.Z
        }

        /**
         * @agent gemini-4-neon
         */
        private fun BlockGetter.hit(context: ClipContext, pos: BlockPos): BlockHitResult? {
            val state = getBlockState(pos)
            val shape = if (context.block == ClipContext.Block.COLLIDER) {
                state.getCollisionShape(this, pos)
            } else {
                state.getShape(this, pos)
            }
            val blockHit = shape.clip(context.from, context.to, pos)
            val fluidHit = clipFluid(context, pos, state.fluidState)
            return nearerHit(context.from, blockHit, fluidHit)
        }

        /**
         * @agent gemini-4-neon
         */
        private fun BlockGetter.clipFluid(
            context: ClipContext,
            pos: BlockPos,
            fluid: FluidState,
        ): BlockHitResult? {
            if (context.fluid == ClipContext.Fluid.NONE || fluid.isEmpty) return null
            if (context.fluid == ClipContext.Fluid.SOURCE_ONLY && !fluid.isSource) return null
            val fluidHeight = fluid.getHeight(this, pos)
            if (fluidHeight <= 0f) return null
            val fluidShape = Shapes.box(
                minX = 0.0,
                minY = 0.0,
                minZ = 0.0,
                maxX = 1.0,
                maxY = fluidHeight.toDouble(),
                maxZ = 1.0,
            )
            return fluidShape.clip(context.from, context.to, pos)
        }

        private fun nearerHit(origin: Vec3, first: BlockHitResult?, second: BlockHitResult?): BlockHitResult? =
            when {
                first == null -> second
                second == null -> first
                origin.distanceToSqr(first.location) <= origin.distanceToSqr(second.location) -> first
                else -> second
            }

        private fun miss(context: ClipContext): BlockHitResult {
            val delta = context.from.subtract(context.to)
            return BlockHitResult.miss(
                context.to, Direction.getApproximateNearest(delta.x, delta.y, delta.z), BlockPos.containing(context.to),
            )
        }

        private fun frac(value: Double) = value - floor(value)

        private const val EPSILON = 1.0E-7
    }
}

/**
 * Air everywhere, for facts of a block state that do not depend on its neighbours.
 *
 * @agent claude-opus-5-5
 */
public object EmptyBlockGetter : BlockGetter {
    override fun getBlockState(pos: BlockPos): BlockState = Blocks.AIR.defaultBlockState()

    override fun getFluidState(pos: BlockPos): FluidState = FluidState.EMPTY

    override val minY: Int get() = 0

    override val height: Int get() = 0
}

/**
 * A ray to trace through blocks: against what stops movement ([Block.COLLIDER]) or what a click hits
 * ([Block.OUTLINE]), through fluids too with [Fluid.ANY], where the game's adapter knows them. [entity] is the one
 * whose collisions count, for blocks that let some through.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 */
public class ClipContext(
    public val from: Vec3,
    public val to: Vec3,
    public val block: Block,
    public val entity: Entity?,
    public val fluid: Fluid = Fluid.NONE,
) {
    /**
     * @agent claude-opus-5-5
     */
    public enum class Block { COLLIDER, OUTLINE }

    /**
     * @agent claude-sonnet-5-5
     */
    public enum class Fluid { NONE, SOURCE_ONLY, ANY }
}

/**
 * @agent claude-opus-5-5
 */
public sealed class HitResult(public val location: Vec3) {
    public abstract val type: Type

    /**
     * @agent claude-opus-5-5
     */
    public enum class Type { MISS, BLOCK, ENTITY }
}

/**
 * @agent claude-opus-5-5
 */
public class BlockHitResult(
    location: Vec3,
    public val direction: Direction,
    public val blockPos: BlockPos,
    public val isInside: Boolean,
    private val miss: Boolean = false,
) : HitResult(location) {

    override val type: Type get() = if (miss) Type.MISS else Type.BLOCK

    public fun withPosition(pos: BlockPos): BlockHitResult = BlockHitResult(location, direction, pos, isInside, miss)

    public companion object {
        @JvmStatic
        public fun miss(location: Vec3, direction: Direction, pos: BlockPos): BlockHitResult =
            BlockHitResult(location, direction, pos, false, true)
    }
}

/**
 * @agent claude-opus-5-5
 */
public class EntityHitResult(public val entity: Entity, location: Vec3) : HitResult(location) {
    override val type: Type get() = Type.ENTITY
}

/**
 * Whether nothing at [pos] stops movement.
 *
 * @agent claude-opus-5-6
 */
internal fun BlockGetter.isPassable(pos: BlockPos): Boolean = getBlockState(pos).getCollisionShape(this, pos).isEmpty

/**
 * Whether a player fits at [feet].
 *
 * @agent claude-opus-5-6
 */
internal fun BlockGetter.isRoom(feet: BlockPos): Boolean = isPassable(feet) && isPassable(feet.above())

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun BlockGetter.isStandable(feet: BlockPos): Boolean {
    val floor = feet.below()
    return isRoom(feet) && getBlockState(floor).isFaceSturdy(this, floor, Direction.UP)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun BlockGetter.isLava(pos: BlockPos): Boolean = getFluidState(pos).type.isSame(Fluids.LAVA)
