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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.natives.NativeBlock
import net.ccbluex.agent.natives.NativeFlag
import net.ccbluex.agent.natives.NativeKind
import net.ccbluex.agent.natives.NativeMechanics
import net.ccbluex.agent.natives.NativeRegistry
import net.ccbluex.agent.natives.NativeShape
import net.ccbluex.agent.natives.NativeState
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.VoxelShape
import net.minecraft.server.v1_8_R3.AxisAlignedBB
import net.minecraft.server.v1_8_R3.BlockFluids
import net.minecraft.server.v1_8_R3.BlockIce
import net.minecraft.server.v1_8_R3.BlockLadder
import net.minecraft.server.v1_8_R3.BlockPackedIce
import net.minecraft.server.v1_8_R3.BlockPosition
import net.minecraft.server.v1_8_R3.BlockSlowSand
import net.minecraft.server.v1_8_R3.BlockVine
import net.minecraft.server.v1_8_R3.BlockWeb
import net.minecraft.server.v1_8_R3.Entity
import net.minecraft.server.v1_8_R3.IBlockAccess
import net.minecraft.server.v1_8_R3.IBlockData
import net.minecraft.server.v1_8_R3.Material
import net.minecraft.server.v1_8_R3.World
import net.minecraft.server.v1_8_R3.Block as McBlock

/**
 * Every 1.8 block state for the native library, by the id chunk sections store. Only blocks with one shape have it
 * here: the others get theirs with the section they are in.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public fun nativeRegistry(): NativeRegistry {
    val states = GameTypes.states()
    val blocks = states.map { it.data.block }.distinct()
    val indices = blocks.withIndex().associate { (index, block) -> block to index }
    return NativeRegistry(
        NativeMechanics.V1_8,
        blocks.map { nativeBlock(it, GameTypes.toAgent(it)) },
        states.map { nativeState(it, indices.getValue(it.data.block)) },
        EntityView.typeIds(),
    )
}

/**
 * @agent claude-opus-5-6
 */
private fun nativeBlock(block: McBlock, agent: Block) = NativeBlock(
    kinds = agent.kinds,
    nativeKinds = buildSet {
        if (block.material.isSolid) add(NativeKind.BLOCKS_FLUID_FLOW)
        when (block) {
            is BlockFluids -> if (block.material == Material.WATER) add(NativeKind.WATER)
            is BlockIce, is BlockPackedIce -> add(NativeKind.ICE)
            is BlockWeb -> add(NativeKind.COBWEB)
            is BlockSlowSand -> add(NativeKind.SOUL_SAND)
            is BlockLadder, is BlockVine -> add(NativeKind.CLIMBABLE)
        }
    },
    friction = block.frictionFactor,
    speedFactor = agent.speedFactor,
    jumpFactor = agent.jumpFactor,
    bounceRestitution = agent.bounceRestitution,
    fallDistanceReduction = agent.fallDistanceReduction,
    id = agent.id,
)

/**
 * @agent claude-opus-5-6
 */
private fun nativeState(state: StateView, block: Int): NativeState {
    val isOpen = state.getOptionalValue(BlockStateProperties.OPEN)
    val toggled = isOpen?.let { state.setValue(BlockStateProperties.OPEN, !it) as StateView } ?: state
    val isOpaque = state.data.block.c()
    return NativeState(
        block = block,
        toggled = toggled.stateId,
        collisionShape = state.fixedShape?.toNative() ?: NativeShape.EMPTY,
        outlineShape = state.fixedShape?.toNative() ?: if (hasOutline(state)) BLOCK else NativeShape.EMPTY,
        flags = mapOf(
            NativeFlag.AIR to state.isAir,
            NativeFlag.REPLACEABLE to state.canBeReplaced(),
            NativeFlag.REQUIRES_TOOL to state.requiresCorrectToolForDrops(),
            NativeFlag.SOLID_RENDER to isOpaque,
            NativeFlag.OCCLUDES to isOpaque,
            NativeFlag.OPEN to (isOpen == true),
        ).filterValues { it }.keys,
        fluid = state.fluidState,
        sturdyFaces = if (state.data.block.u()) Direction.entries.toSet() else emptySet(),
        facing = state.getOptionalValue(BlockStateProperties.FACING),
        destroySpeed = state.destroySpeed,
    )
}

private val BLOCK = NativeShape(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0))

/**
 * @agent claude-opus-5-6
 */
private fun hasOutline(state: StateView) = !state.isAir && state.data.block !is BlockFluids

/**
 * @agent claude-opus-5-6
 */
internal fun VoxelShape.toNative(): NativeShape =
    NativeShape(toAabbs().flatMap { listOf(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) }.toDoubleArray())

/**
 * Whether the block has the same collision box in every state and place: no class below Block works out its own.
 *
 * @agent claude-opus-5-6
 */
internal fun hasFixedShape(block: McBlock): Boolean {
    val (world, pos, data) = Triple(World::class.java, BlockPosition::class.java, IBlockData::class.java)
    val box = AxisAlignedBB::class.java
    return generateSequence<Class<*>>(block.javaClass) { it.superclass }.takeWhile { it != McBlock::class.java }
        .none { type ->
            type.declares("a", world, pos, data) || type.declares("updateShape", IBlockAccess::class.java, pos) ||
                type.declares("a", world, pos, data, box, List::class.java, Entity::class.java)
        }
}

/**
 * @agent claude-opus-5-6
 */
private fun Class<*>.declares(name: String, vararg parameters: Class<*>): Boolean =
    declaredMethods.any { it.name == name && it.parameterTypes.contentEquals(parameters) }
