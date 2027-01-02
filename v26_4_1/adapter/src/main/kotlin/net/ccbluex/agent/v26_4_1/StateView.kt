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

package net.ccbluex.agent.v26_4_1

import com.google.common.collect.MapMaker
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.EmptyBlockGetter
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BedPart
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.ChestType
import net.ccbluex.agent.world.block.DoubleBlockHalf
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.block.FluidState
import net.ccbluex.agent.world.block.Half
import net.ccbluex.agent.world.block.Property
import net.ccbluex.agent.world.block.Shapes
import net.ccbluex.agent.world.block.SlabType
import net.ccbluex.agent.world.block.VoxelShape
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.BonemealSource
import net.minecraft.world.level.block.BonemealableBlock
import net.minecraft.world.level.block.CocoaBlock
import net.minecraft.world.level.block.CropBlock
import net.minecraft.world.level.block.IcicleBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.NetherWartBlock
import net.minecraft.world.level.block.PointedDripstoneBlock
import net.minecraft.world.level.block.SpeleothemBlock
import net.minecraft.world.level.block.SweetBerryBushBlock
import net.minecraft.world.level.block.state.properties.SpeleothemThickness
import net.minecraft.world.level.material.Fluids
import java.util.concurrent.ConcurrentMap
import java.util.concurrent.atomic.AtomicReferenceArray
import net.minecraft.core.BlockPos as McBlockPos
import net.minecraft.core.Direction as McDirection
import net.minecraft.world.level.BlockGetter as McBlockGetter
import net.minecraft.world.level.EmptyBlockGetter as McEmptyBlockGetter
import net.minecraft.world.level.block.state.BlockState as McBlockState
import net.minecraft.world.level.block.state.properties.BedPart as McBedPart
import net.minecraft.world.level.block.state.properties.BlockStateProperties as McProperties
import net.minecraft.world.level.block.state.properties.ChestType as McChestType
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf as McDoubleBlockHalf
import net.minecraft.world.level.block.state.properties.Half as McHalf
import net.minecraft.world.level.block.state.properties.Property as McProperty
import net.minecraft.world.level.block.state.properties.SlabType as McSlabType
import net.minecraft.world.level.material.FluidState as McFluidState
import net.minecraft.world.phys.shapes.Shapes as McShapes
import net.minecraft.world.phys.shapes.VoxelShape as McVoxelShape

/**
 * One state of the game's blocks; one instance per state, made by [toAgent].
 *
 * @agent claude-opus-5-5
 */
internal class StateView(val handle: McBlockState) : BlockState(handle.block.toAgent()) {

    override val isAir: Boolean = handle.isAir

    override val fluidState: FluidState = handle.fluidState.toAgent()

    override fun getCollisionShape(level: BlockGetter, pos: BlockPos): VoxelShape =
        handle.getCollisionShape(level.toMinecraft(), pos.toMinecraft()).toAgent()

    override fun getShape(level: BlockGetter, pos: BlockPos): VoxelShape =
        handle.getShape(level.toMinecraft(), pos.toMinecraft()).toAgent()

    /**
     * @agent gemini-4-neon
     */
    override fun isFaceSturdy(level: BlockGetter, pos: BlockPos, direction: Direction): Boolean =
        handle.isFaceSturdy(level.toMinecraft(), pos.toMinecraft(), direction.toMinecraft())

    override fun getDestroySpeed(level: BlockGetter, pos: BlockPos): Float =
        handle.getDestroySpeed(level.toMinecraft(), pos.toMinecraft())

    override fun canBeReplaced(): Boolean = handle.canBeReplaced()

    override fun canOcclude(): Boolean = handle.canOcclude()

    override val isSolidRender: Boolean get() = handle.isSolidRender

    /**
     * @agent claude-opus-5-6
     */
    override val isStalagmiteTip: Boolean = (handle.block is PointedDripstoneBlock || handle.block is IcicleBlock) &&
        handle.getValue(SpeleothemBlock.TIP_DIRECTION) == McDirection.UP &&
        handle.getValue(SpeleothemBlock.THICKNESS) == SpeleothemThickness.TIP

    override fun canSurvive(level: Level, pos: BlockPos): Boolean =
        handle.canSurvive(level.toMinecraft(), pos.toMinecraft())

    override val isMaxAge: Boolean
        get() = when (val block = handle.block) {
            is CropBlock -> block.isMaxAge(handle)
            is NetherWartBlock -> handle.getValue(NetherWartBlock.AGE) >= NetherWartBlock.MAX_AGE
            is CocoaBlock -> handle.getValue(CocoaBlock.AGE) >= CocoaBlock.MAX_AGE
            is SweetBerryBushBlock -> handle.getValue(SweetBerryBushBlock.AGE) >= SweetBerryBushBlock.MAX_AGE
            else -> false
        }

    override fun isValidBonemealTarget(level: Level, pos: BlockPos): Boolean =
        (handle.block as? BonemealableBlock)
            ?.isValidBonemealTarget(level.toMinecraft(), pos.toMinecraft(), handle, BonemealSource.INTERACTION) == true

    override val placedValues: List<Any> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        handle.values.filter { it.property() in PLACED_PROPERTIES }.toList()
    }

    override val usedValues: List<Any> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        handle.values.filter {
            it.property() in USED_PROPERTIES || handle.block is LeverBlock && it.property() == McProperties.POWERED
        }.toList()
    }

    override fun requiresCorrectToolForDrops(): Boolean = handle.requiresCorrectToolForDrops()

    override fun hasBlockEntity(): Boolean = handle.hasBlockEntity()

    override fun isCollisionShapeFullBlock(level: BlockGetter, pos: BlockPos): Boolean =
        handle.isCollisionShapeFullBlock(level.toMinecraft(), pos.toMinecraft())

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> getOptionalValue(property: Property<T>): T? {
        val game = property.toMinecraft() ?: return null
        val value = handle.getOptionalValue(game).orElse(null) ?: return null
        return fromGame(value) as T?
    }

    override fun <T : Any> setValue(property: Property<T>, value: T): BlockState {
        val game = property.toMinecraft() ?: return this
        if (!handle.hasProperty(game)) return this
        return setGame(game, value).toAgent()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <V : Comparable<V>> setGame(property: McProperty<V>, value: Any): McBlockState =
        handle.setValue(property, toGame(value) as V)

    private companion object {
        val PLACED_PROPERTIES: Set<McProperty<*>> = setOf(
            McProperties.FACING, McProperties.HORIZONTAL_FACING, McProperties.FACING_HOPPER,
            McProperties.VERTICAL_DIRECTION, McProperties.AXIS, McProperties.HORIZONTAL_AXIS, McProperties.HALF,
            McProperties.DOUBLE_BLOCK_HALF, McProperties.SLAB_TYPE, McProperties.ROTATION_16,
            McProperties.ATTACH_FACE, McProperties.DOOR_HINGE, McProperties.ORIENTATION, McProperties.CHEST_TYPE,
        )

        val USED_PROPERTIES: Set<McProperty<*>> = setOf(
            McProperties.OPEN,
            McProperties.DELAY,
            McProperties.MODE_COMPARATOR,
        )

        /**
         * @agent claude-opus-5-5
         * @agent gemini-4-neon
         */
        fun Property<*>.toMinecraft(): McProperty<*>? = when (this) {
            BlockStateProperties.OPEN -> McProperties.OPEN
            BlockStateProperties.DOUBLE_BLOCK_HALF -> McProperties.DOUBLE_BLOCK_HALF
            BlockStateProperties.HALF -> McProperties.HALF
            BlockStateProperties.HORIZONTAL_FACING -> McProperties.HORIZONTAL_FACING
            BlockStateProperties.SLAB_TYPE -> McProperties.SLAB_TYPE
            BlockStateProperties.BED_PART -> McProperties.BED_PART
            BlockStateProperties.FACING -> McProperties.FACING
            BlockStateProperties.WATERLOGGED -> McProperties.WATERLOGGED
            BlockStateProperties.CHEST_TYPE -> McProperties.CHEST_TYPE
            BlockStateProperties.DRAG -> McProperties.DRAG
            else -> null
        }

        fun fromGame(value: Any): Any = when (value) {
            is McDirection -> value.toAgent()
            is McDoubleBlockHalf -> DoubleBlockHalf.valueOf(value.name)
            is McHalf -> Half.valueOf(value.name)
            is McSlabType -> SlabType.valueOf(value.name)
            is McBedPart -> BedPart.valueOf(value.name)
            is McChestType -> ChestType.valueOf(value.name)
            else -> value
        }

        fun toGame(value: Any): Any = when (value) {
            is Direction -> value.toMinecraft()
            is DoubleBlockHalf -> McDoubleBlockHalf.valueOf(value.name)
            is Half -> McHalf.valueOf(value.name)
            is SlabType -> McSlabType.valueOf(value.name)
            is BedPart -> McBedPart.valueOf(value.name)
            is ChestType -> McChestType.valueOf(value.name)
            else -> value
        }
    }
}

private val states = AtomicReferenceArray<StateView?>(Block.BLOCK_STATE_REGISTRY.size())

/**
 * The library's state for the game's [this]; the same instance every time.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public fun McBlockState.toAgent(): BlockState {
    val id = Block.getId(this)
    states.get(id)?.let { return it }
    val view = StateView(this)
    return states.compareAndExchange(id, null, view) ?: view
}

/**
 * @agent claude-opus-5-5
 */
public fun BlockState.toMinecraft(): McBlockState = (this as StateView).handle

/**
 * @agent claude-opus-5-5
 */
internal fun McFluidState.toAgent(): FluidState = when {
    isEmpty -> FluidState.EMPTY
    else -> FluidState(
        when {
            type === Fluids.WATER -> Fluid.WATER
            type === Fluids.LAVA -> Fluid.LAVA
            else -> Fluid.EMPTY
        },
        isSource,
        amount,
    )
}

private val shapes: ConcurrentMap<McVoxelShape, VoxelShape> = MapMaker().weakKeys().makeMap()

/**
 * The boxes of [this]; full and empty blocks become [Shapes.block] and [Shapes.empty].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public fun McVoxelShape.toAgent(): VoxelShape = when {
    this === McShapes.block() -> Shapes.block()
    isEmpty -> Shapes.empty()
    else -> shapes.computeIfAbsent(this) { shape ->
        val boxes = shape.toAabbs()
        val array = DoubleArray(boxes.size * 6)
        boxes.forEachIndexed { i, box ->
            array[i * 6] = box.minX
            array[i * 6 + 1] = box.minY
            array[i * 6 + 2] = box.minZ
            array[i * 6 + 3] = box.maxX
            array[i * 6 + 4] = box.maxY
            array[i * 6 + 5] = box.maxZ
        }
        VoxelShape(array)
    }
}

/**
 * Blocks the library reads that the game also reads, such as a level or a snapshot of one.
 *
 * @agent claude-opus-5-5
 */
public interface GameBlocks {
    public val blocks: McBlockGetter
}

/**
 * The game's view of [this]: the game's own getter behind a [GameBlocks], otherwise one that asks [this].
 *
 * @agent claude-opus-5-5
 */
public fun BlockGetter.toMinecraft(): McBlockGetter = when (this) {
    is GameBlocks -> blocks
    EmptyBlockGetter -> McEmptyBlockGetter.INSTANCE
    else -> AgentBlocks(this)
}

/**
 * The game's getter over the library's [blocks], for shapes that depend on neighbours.
 *
 * @agent claude-opus-5-5
 */
private class AgentBlocks(private val blocks: BlockGetter) : McBlockGetter {
    override fun getBlockEntity(pos: McBlockPos) = null

    override fun getBlockState(pos: McBlockPos): McBlockState =
        blocks.getBlockState(pos.toAgent()).toMinecraft()

    override fun getFluidState(pos: McBlockPos): McFluidState = getBlockState(pos).fluidState

    override fun getHeight(): Int = blocks.height

    override fun getMinY(): Int = blocks.minY
}
