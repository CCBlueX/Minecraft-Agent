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
import net.ccbluex.agent.natives.BlockEntry
import net.ccbluex.agent.natives.BlockFlag
import net.ccbluex.agent.natives.BlockRegistries
import net.ccbluex.agent.natives.BlockRegistry
import net.ccbluex.agent.natives.BlockShape
import net.ccbluex.agent.natives.BlockStateEntry
import net.ccbluex.agent.natives.MovementKind
import net.ccbluex.agent.natives.MovementRules
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.block.FluidState
import net.minecraft.core.Direction.Axis
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.tags.BlockItemTags
import net.minecraft.tags.BlockTags
import net.minecraft.tags.ItemTags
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
public fun blockRegistry(): BlockRegistry = BlockRegistry(
    MovementRules.V26_4_1,
    BuiltInRegistries.BLOCK.map(::blockEntry),
    blockStateEntries(),
    BuiltInRegistries.ENTITY_TYPE.keySet().map { it.toString() },
)

/**
 * @agent claude-opus-5-6
 */
internal fun blockStateEntries(): List<BlockStateEntry> {
    val indices = IdentityHashMap<Block, Int>()
    BuiltInRegistries.BLOCK.forEachIndexed { index, block -> indices[block] = index }
    val shapes = IdentityHashMap<McVoxelShape, BlockShape>()
    fun shape(shape: McVoxelShape) = shapes.getOrPut(shape) { shape.toNative() }
    return Block.BLOCK_STATE_REGISTRY.map { state ->
        BlockStateEntry(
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
 * The [blockRegistry] every level shares until a data pack reload.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun lastingRegistry(): BlockRegistry = BlockEntries.registry()

/**
 * The registry for the tags bound now, made once per data pack.
 *
 * @agent claude-opus-5-6
 */
internal object BlockEntries {

    private val tags = KINDS.values + MOVEMENT_KINDS.keys
    private val registries = BlockRegistries(::blockRegistry)

    /**
     * The registry made last; null before the first search.
     */
    val last: BlockRegistry? get() = registries.last

    fun registry(): BlockRegistry =
        registries.registry(
            tags.map { BuiltInRegistries.BLOCK.getTagOrEmpty(it).toList() } +
                listOf(BuiltInRegistries.ITEM.getTagOrEmpty(ItemTags.ARROWS).toList()),
        )
}

private val KINDS = mapOf(BlockKind.FENCE to BlockTags.FENCES, BlockKind.WALL to BlockTags.WALLS)
private val MOVEMENT_KINDS = mapOf(
    BlockTags.CLIMBABLE to MovementKind.CLIMBABLE,
    BlockTags.SUPPRESSES_BOUNCE to MovementKind.SUPPRESSES_BOUNCE,
    BlockTags.BLOCKS_FLUID_FLOW to MovementKind.BLOCKS_FLUID_FLOW,
    BlockTags.FALL_DAMAGE_RESETTING to MovementKind.RESETS_FALL_DISTANCE,
    BlockTags.TURNS_INTO_FARMLAND to MovementKind.TURNS_INTO_FARMLAND,
    BlockTags.SUPPORTS_CROPS to MovementKind.SUPPORTS_CROPS,
    BlockTags.SUPPORTS_NETHER_WART to MovementKind.SUPPORTS_NETHER_WART,
    BlockTags.OVERWORLD_NATURAL_LOGS to MovementKind.NATURAL_LOG,
    BlockItemTags.CRIMSON_STEMS.block() to MovementKind.NATURAL_LOG,
    BlockItemTags.WARPED_STEMS.block() to MovementKind.NATURAL_LOG,
    BlockTags.LEAVES to MovementKind.LEAVES,
    BlockTags.WART_BLOCKS to MovementKind.LEAVES,
)
private val OPEN = BlockStateProperties.OPEN

/**
 * @agent claude-opus-5-6
 */
internal fun blockEntry(block: Block) = BlockEntry(
    kinds = block.toAgent().kinds - KINDS.keys + KINDS.filterValues(block.builtInRegistryHolder()::`is`).keys,
    movementKinds = movementKinds(block),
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
private fun movementKinds(block: Block): Set<MovementKind> = buildSet {
    when (block) {
        Blocks.WATER -> add(MovementKind.WATER)
        Blocks.HONEY_BLOCK -> add(MovementKind.HONEY)
        Blocks.POWDER_SNOW -> add(MovementKind.POWDER_SNOW)
        Blocks.BUBBLE_COLUMN -> add(MovementKind.BUBBLE_COLUMN)
        Blocks.MAGMA_BLOCK -> add(MovementKind.MAGMA)
        Blocks.WITHER_ROSE -> add(MovementKind.WITHER_ROSE)
        is CampfireBlock -> add(MovementKind.CAMPFIRE)
        is IceBlock -> add(MovementKind.ICE)
        is WebBlock -> add(MovementKind.COBWEB)
        is ScaffoldingBlock -> add(MovementKind.SCAFFOLDING)
        is SoulSandBlock -> add(MovementKind.SOUL_SAND)
    }
    addAll(MOVEMENT_KINDS.filterKeys(block.builtInRegistryHolder()::`is`).values)
}

/**
 * @agent claude-opus-5-6
 */
private fun flags(state: BlockState): Set<BlockFlag> = mapOf(
    BlockFlag.AIR to state.isAir,
    BlockFlag.REPLACEABLE to state.canBeReplaced(),
    BlockFlag.REQUIRES_TOOL to state.requiresCorrectToolForDrops(),
    BlockFlag.SOLID_RENDER to state.isSolidRender,
    BlockFlag.OCCLUDES to state.canOcclude(),
    BlockFlag.MAX_AGE to state.toAgent().isMaxAge,
    BlockFlag.OPEN to state.has(OPEN, true),
    BlockFlag.UPPER_HALF to state.has(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
    BlockFlag.DRAGS_DOWN to state.has(BlockStateProperties.DRAG, true),
    BlockFlag.UNSTABLE to
        (state.has(BlockStateProperties.BOTTOM, true) && !state.has(BlockStateProperties.STABILITY_DISTANCE, 0)),
    BlockFlag.STALAGMITE to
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
internal fun McVoxelShape.toNative(): BlockShape {
    if (isEmpty) return BlockShape.EMPTY
    val boxes = toAabbs().flatMap { listOf(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) }
    return BlockShape(boxes.toDoubleArray(), Axis.entries.map { getCoords(it).toDoubleArray() })
}
