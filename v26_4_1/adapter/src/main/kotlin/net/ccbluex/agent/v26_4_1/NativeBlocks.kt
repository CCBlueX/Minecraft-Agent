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

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.natives.NativeBlock
import net.ccbluex.agent.natives.NativeFlag
import net.ccbluex.agent.natives.NativeKind
import net.ccbluex.agent.natives.NativeMechanics
import net.ccbluex.agent.natives.NativeRegistries
import net.ccbluex.agent.natives.NativeRegistry
import net.ccbluex.agent.natives.NativeShape
import net.ccbluex.agent.natives.NativeState
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.block.FluidState
import net.minecraft.core.Direction.Axis
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CampfireBlock
import net.minecraft.world.level.block.IceBlock
import net.minecraft.world.level.block.ScaffoldingBlock
import net.minecraft.world.level.block.SoulSandBlock
import net.minecraft.world.level.block.WebBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.block.state.properties.SpeleothemThickness
import net.minecraft.world.level.material.FlowingFluid
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.phys.shapes.CollisionContext
import java.util.IdentityHashMap
import net.minecraft.core.BlockPos as McBlockPos
import net.minecraft.core.Direction as McDirection
import net.minecraft.world.level.block.state.properties.Property as McProperty
import net.minecraft.world.level.material.FluidState as McFluidState
import net.minecraft.world.phys.shapes.VoxelShape as McVoxelShape

/**
 * Every block state of the game for the native library. Tags decide some of it, so a registry made before a data pack
 * reload is out of date.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun nativeRegistry(): NativeRegistry = NativeRegistry(
    NativeMechanics.V26_4_1,
    BuiltInRegistries.BLOCK.map(::nativeBlock),
    nativeStates(),
    BuiltInRegistries.ENTITY_TYPE.keySet().map { it.toString() },
)

/**
 * @agent claude-opus-5-6
 */
internal fun nativeStates(): List<NativeState> {
    val indices = IdentityHashMap<Block, Int>()
    BuiltInRegistries.BLOCK.forEachIndexed { index, block -> indices[block] = index }
    val shapes = IdentityHashMap<McVoxelShape, NativeShape>()
    fun shape(shape: McVoxelShape) = shapes.getOrPut(shape) { shape.toNative() }
    return Block.BLOCK_STATE_REGISTRY.map { state ->
        NativeState(
            block = indices.getValue(state.block),
            toggled = Block.getId(if (state.hasProperty(OPEN)) state.cycle(OPEN) else state),
            collisionShape = shape(state.collisionShapeAt(McBlockPos.ZERO)),
            outlineShape = shape(state.getShape(EmptyBlockGetter.INSTANCE, McBlockPos.ZERO)),
            flags = flags(state),
            fluid = state.fluidState.toNative(),
            sturdyFaces = Direction.entries.filterTo(HashSet()) {
                state.isFaceSturdy(EmptyBlockGetter.INSTANCE, McBlockPos.ZERO, it.toMinecraft())
            },
            facing = (state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING).orElse(null)
                ?: state.getOptionalValue(BlockStateProperties.FACING).orElse(null))?.toAgent(),
            destroySpeed = state.getDestroySpeed(EmptyBlockGetter.INSTANCE, McBlockPos.ZERO),
        )
    }
}

/**
 * The [nativeRegistry] every level shares until a data pack reload.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun lastingRegistry(): NativeRegistry = NativeBlocks.registry()

/**
 * The registry for the tags bound now, made once per data pack.
 *
 * @agent claude-opus-5-6
 */
internal object NativeBlocks {

    private val tags = listOf(
        BlockTags.CLIMBABLE, BlockTags.SUPPRESSES_BOUNCE, BlockTags.BLOCKS_FLUID_FLOW,
        BlockTags.FALL_DAMAGE_RESETTING,
    )
    private val registries = NativeRegistries(::nativeRegistry)

    /**
     * The registry made last; null before the first search.
     */
    val last: NativeRegistry? get() = registries.last

    fun registry(): NativeRegistry =
        registries.registry(tags.map { BuiltInRegistries.BLOCK.getTagOrEmpty(it).toList() })
}

private val OPEN = BlockStateProperties.OPEN

/**
 * @agent claude-opus-5-6
 */
internal fun nativeBlock(block: Block) = NativeBlock(
    kinds = block.toAgent().kinds,
    nativeKinds = nativeKinds(block),
    friction = block.friction,
    speedFactor = block.speedFactor,
    jumpFactor = block.jumpFactor,
    bounceRestitution = block.bounceRestitution,
    fallDistanceReduction = block.fallDistanceReduction,
    id = BuiltInRegistries.BLOCK.getKey(block).toString(),
)

/**
 * @agent claude-opus-5-6
 */
private fun nativeKinds(block: Block): Set<NativeKind> = buildSet {
    when (block) {
        Blocks.WATER -> add(NativeKind.WATER)
        Blocks.HONEY_BLOCK -> add(NativeKind.HONEY)
        Blocks.POWDER_SNOW -> add(NativeKind.POWDER_SNOW)
        Blocks.BUBBLE_COLUMN -> add(NativeKind.BUBBLE_COLUMN)
        Blocks.MAGMA_BLOCK -> add(NativeKind.MAGMA)
        Blocks.WITHER_ROSE -> add(NativeKind.WITHER_ROSE)
        is CampfireBlock -> add(NativeKind.CAMPFIRE)
        is IceBlock -> add(NativeKind.ICE)
        is WebBlock -> add(NativeKind.COBWEB)
        is ScaffoldingBlock -> add(NativeKind.SCAFFOLDING)
        is SoulSandBlock -> add(NativeKind.SOUL_SAND)
    }
    val holder = block.builtInRegistryHolder()
    if (holder.`is`(BlockTags.CLIMBABLE)) add(NativeKind.CLIMBABLE)
    if (holder.`is`(BlockTags.SUPPRESSES_BOUNCE)) add(NativeKind.SUPPRESSES_BOUNCE)
    if (holder.`is`(BlockTags.BLOCKS_FLUID_FLOW)) add(NativeKind.BLOCKS_FLUID_FLOW)
    if (holder.`is`(BlockTags.FALL_DAMAGE_RESETTING)) add(NativeKind.RESETS_FALL_DISTANCE)
}

/**
 * @agent claude-opus-5-6
 */
private fun flags(state: BlockState): Set<NativeFlag> = mapOf(
    NativeFlag.AIR to state.isAir,
    NativeFlag.REPLACEABLE to state.canBeReplaced(),
    NativeFlag.REQUIRES_TOOL to state.requiresCorrectToolForDrops(),
    NativeFlag.SOLID_RENDER to state.isSolidRender,
    NativeFlag.OCCLUDES to state.canOcclude(),
    NativeFlag.MAX_AGE to state.toAgent().isMaxAge,
    NativeFlag.OPEN to state.has(OPEN, true),
    NativeFlag.UPPER_HALF to state.has(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
    NativeFlag.DRAGS_DOWN to state.has(BlockStateProperties.DRAG, true),
    NativeFlag.UNSTABLE to
        (state.has(BlockStateProperties.BOTTOM, true) && !state.has(BlockStateProperties.STABILITY_DISTANCE, 0)),
    NativeFlag.STALAGMITE to
        (state.has(BlockStateProperties.VERTICAL_DIRECTION, McDirection.UP) &&
            state.has(BlockStateProperties.SPELEOTHEM_THICKNESS, SpeleothemThickness.TIP)),
).filterValues { it }.keys

/**
 * @agent claude-opus-5-6
 */
private fun <T : Comparable<T>> BlockState.has(property: McProperty<T>, value: T): Boolean =
    getOptionalValue(property).orElse(null) == value

/**
 * @agent claude-opus-5-6
 */
private fun McFluidState.toNative(): FluidState = when ((type as? FlowingFluid)?.source?.type) {
    Fluids.WATER -> FluidState(Fluid.WATER, isSource, amount)
    Fluids.LAVA -> FluidState(Fluid.LAVA, isSource, amount)
    else -> FluidState.EMPTY
}

/**
 * The shape that stops a player who stands above [pos] and does not sneak; the library knows the other shapes of
 * scaffolding and powder snow.
 *
 * @agent claude-opus-5-6
 */
internal fun BlockState.collisionShapeAt(pos: McBlockPos): McVoxelShape =
    getCollisionShape(EmptyBlockGetter.INSTANCE, pos, CollisionContext.empty())

/**
 * @agent claude-opus-5-6
 */
internal fun McVoxelShape.toNative(): NativeShape {
    if (isEmpty) return NativeShape.EMPTY
    val boxes = toAabbs().flatMap { listOf(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) }
    return NativeShape(boxes.toDoubleArray(), Axis.entries.map { getCoords(it).toDoubleArray() })
}
