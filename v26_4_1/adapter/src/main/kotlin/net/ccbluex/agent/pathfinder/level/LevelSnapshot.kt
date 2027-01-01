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

package net.ccbluex.agent.pathfinder.level

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.natives.NativeRegion
import net.ccbluex.agent.natives.NativeRegistry
import net.ccbluex.agent.natives.NativeSnapshot
import net.ccbluex.agent.natives.NativeWorld
import net.ccbluex.agent.v26_4_1.GameBlocks
import net.ccbluex.agent.v26_4_1.NativeBlocks
import net.ccbluex.agent.v26_4_1.putStates
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.block.BlockState
import net.minecraft.core.SectionPos
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.level.levelgen.structure.BoundingBox
import net.minecraft.world.level.material.FluidState
import net.minecraft.core.BlockPos as McBlockPos
import net.minecraft.world.level.block.state.BlockState as McBlockState

/**
 * Block states copied from a world, safe to read from any thread.
 *
 * From LiquidBounce: [WorldSnapshot.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/world/WorldSnapshot.kt#L32-L70)
 *
 * @agent claude-opus-5-5
 */
public class LevelSnapshot internal constructor(
    override val minY: Int,
    override val height: Int,
    private val sections: Long2ObjectOpenHashMap<PalettedContainer<McBlockState>?>,
    private val borderMinX: Double,
    private val borderMaxX: Double,
    private val borderMinZ: Double,
    private val borderMaxZ: Double,
) : LevelBlocks, GameBlocks, NativeSnapshot {

    override val blocks: BlockGetter = object : BlockGetter {
        override fun getBlockState(pos: McBlockPos): McBlockState = state(pos.x, pos.y, pos.z)

        override fun getFluidState(pos: McBlockPos): FluidState = getBlockState(pos).fluidState

        override fun getBlockEntity(pos: McBlockPos): BlockEntity? = null

        override fun getHeight(): Int = height

        override fun getMinY(): Int = minY
    }

    override fun isKnown(x: Int, y: Int, z: Int): Boolean =
        y >= minY && y < minY + height && sections.containsKey(sectionKey(x, y, z))

    override fun isInsideBorder(x: Double, z: Double): Boolean =
        x >= borderMinX && x < borderMaxX && z >= borderMinZ && z < borderMaxZ

    override fun getBlockState(pos: BlockPos): BlockState = state(pos.x, pos.y, pos.z).toAgent()

    private fun state(x: Int, y: Int, z: Int): McBlockState {
        if (y < minY || y >= minY + height) {
            return VOID_AIR
        }

        val key = sectionKey(x, y, z)
        val states = sections.get(key) ?: return if (sections.containsKey(key)) AIR else VOID_AIR
        return states.get(
            SectionPos.sectionRelative(x),
            SectionPos.sectionRelative(y),
            SectionPos.sectionRelative(z),
        )
    }

    @InternalAgentApi
    override val registry: NativeRegistry get() = NativeBlocks.registry()

    @InternalAgentApi
    override val stateCount: Int get() = Block.BLOCK_STATE_REGISTRY.size()

    @InternalAgentApi
    override fun stateById(id: Int): BlockState = Block.stateById(id).toAgent()

    /**
     * @agent claude-opus-5-6
     */
    @InternalAgentApi
    override fun toNative(): NativeRegion = NativeWorld(registry, minY, height).use { world ->
        world.setBorder(borderMinX, borderMinZ, borderMaxX, borderMaxZ)
        val box = BoundingBox.encapsulatingPositions(sections.keys.map { SectionPos.of(it).origin() }).orElse(EMPTY)
        for ((key, states) in sections.long2ObjectEntrySet().map { it.longKey to it.value }) {
            val (x, y, z) = Triple(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key))
            if (states == null) world.putAir(x, y, z) else world.putStates(x, y, z, states)
        }
        world.region(BlockPos(box.minX(), box.minY(), box.minZ()), BlockPos(box.maxX(), box.maxY(), box.maxZ()))
    }

    private companion object {
        val EMPTY = BoundingBox(McBlockPos.ZERO)
        val AIR: McBlockState = Blocks.AIR.defaultBlockState()
        val VOID_AIR: McBlockState = Blocks.VOID_AIR.defaultBlockState()

        fun sectionKey(x: Int, y: Int, z: Int) = SectionPos.asLong(
            SectionPos.blockToSectionCoord(x),
            SectionPos.blockToSectionCoord(y),
            SectionPos.blockToSectionCoord(z),
        )
    }
}
