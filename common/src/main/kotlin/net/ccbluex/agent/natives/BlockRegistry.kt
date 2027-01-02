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

package net.ccbluex.agent.natives

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.FluidState
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.lang.foreign.ValueLayout.JAVA_SHORT

/**
 * The movement rules of a game version, in the library's order.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class MovementRules { V1_8, V1_20_6, V26_3, V26_4_1 }

/**
 * What movement and farming ask about a block beyond its [BlockKind]s, in the library's order.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class MovementKind {
    WATER,
    ICE,
    COBWEB,
    HONEY,
    POWDER_SNOW,
    SCAFFOLDING,
    BUBBLE_COLUMN,
    CLIMBABLE,
    SUPPRESSES_BOUNCE,
    BLOCKS_FLUID_FLOW,
    RESETS_FALL_DISTANCE,
    SOUL_SAND,
    MAGMA,
    CAMPFIRE,
    WITHER_ROSE,
    TURNS_INTO_FARMLAND,
    SUPPORTS_CROPS,
    SUPPORTS_NETHER_WART,
    NATURAL_LOG, LEAVES,
}

/**
 * Facts about one block state, in the library's order.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class BlockFlag {
    AIR,
    REPLACEABLE,
    REQUIRES_TOOL,
    SOLID_RENDER,
    OCCLUDES,
    OPEN,
    UPPER_HALF,
    MAX_AGE,
    DRAGS_DOWN,
    UNSTABLE,
    STALAGMITE,
}

/**
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class BlockEntry(
    public val kinds: Set<BlockKind>,
    public val movementKinds: Set<MovementKind>,
    public val friction: Float,
    public val speedFactor: Float,
    public val jumpFactor: Float,
    public val bounceRestitution: Float,
    public val fallDistanceReduction: Float,
    public val id: String,
)

/**
 * One block state; [block] and [toggled], the state after opening or closing it, are indices.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class BlockStateEntry(
    public val block: Int,
    public val toggled: Int,
    public val collisionShape: BlockShape,
    public val outlineShape: BlockShape,
    public val flags: Set<BlockFlag>,
    public val fluid: FluidState,
    public val sturdyFaces: Set<Direction>,
    public val facing: Direction?,
    public val destroySpeed: Float,
)

/**
 * Every block state of a game version by its id, pushed to the library once. State 0 is air. [entityTypes] are the ids
 * [net.ccbluex.agent.world.entity.Entity.typeId] gives.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class BlockRegistry(
    mechanics: MovementRules,
    blocks: List<BlockEntry>,
    states: List<BlockStateEntry>,
    entityTypes: List<String>,
) {

    internal val stateCount: Int = states.size

    internal val segment: MemorySegment = Arena.ofConfined().use { arena ->
        val shapes = ShapeTable()
        val blockTable = arena.allocate(JAVA_LONG, blocks.size * BLOCK / Long.SIZE_BYTES)
        blocks.forEachIndexed { index, block -> write(block, blockTable.asSlice(index * BLOCK, BLOCK)) }
        val stateTable = arena.allocate(JAVA_INT, states.size * STATE / Int.SIZE_BYTES)
        states.forEachIndexed { index, state -> write(state, shapes, stateTable.asSlice(index * STATE, STATE)) }
        val numbers = shapes.numbers()
        create(Arena.ofAuto(), FREE) { out ->
            NEW.invoke(
                mechanics.ordinal.toByte(), blockTable, blocks.size, stateTable, states.size,
                arena.allocate(shapes.counts().byteSize(), 2).copyFrom(shapes.counts()), shapes.size,
                arena.allocateFrom(JAVA_DOUBLE, *numbers), numbers.size, out,
            )
        }
    }

    /**
     * What the game itself lets a player enter, break and place into.
     */
    internal val rules: BlockUseRules by lazy { BlockUseRules(this) }

    /**
     * Makes ahead what the first player of the library would wait for; on any thread.
     */
    public fun prepare() {
        catalog
        rehearse(this)
    }

    private val blockNames = blocks.map { it.id }

    /**
     * The items, blocks and entity types of the game, whose items have to be defined by then.
     */
    internal val catalog: Catalog by lazy { Catalog(blockNames, entityTypes) }

    internal companion object {
        private const val BLOCK = 32L
        private const val STATE = 20L
        private const val NO_FACING = -1

        private val NEW = NativeLibrary.function(
            "ma_registry_new", JAVA_BYTE, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT,
            ADDRESS,
        )
        private val FREE = NativeLibrary.function("ma_registry_free", ADDRESS)
        private val NEW_RULES = NativeLibrary.function(
            "ma_rules_new", ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS,
        )
        private val FREE_RULES = NativeLibrary.function("ma_rules_free", ADDRESS)

        fun rules(
            registry: MemorySegment,
            blocks: MemorySegment,
            blockCount: Int,
            areas: MemorySegment,
            areaCount: Int,
        ): MemorySegment = create(Arena.ofAuto(), FREE_RULES) { out ->
            NEW_RULES.invoke(registry, blocks, blockCount, areas, areaCount, MemorySegment.NULL, 0, out)
        }

        private fun write(block: BlockEntry, to: MemorySegment) {
            val kinds = block.kinds.fold(0L) { bits, kind -> bits or (1L shl kind.ordinal) }
            val all = block.movementKinds.fold(kinds) { bits, kind ->
                bits or (1L shl BlockKind.entries.size + kind.ordinal)
            }
            to.set(JAVA_LONG, 0, all)
            to.set(JAVA_FLOAT, 8, block.friction)
            to.set(JAVA_FLOAT, 12, block.speedFactor)
            to.set(JAVA_FLOAT, 16, block.jumpFactor)
            to.set(JAVA_FLOAT, 20, block.bounceRestitution)
            to.set(JAVA_FLOAT, 24, block.fallDistanceReduction)
        }

        private fun write(state: BlockStateEntry, shapes: ShapeTable, to: MemorySegment) {
            to.set(JAVA_FLOAT, 0, state.destroySpeed)
            to.set(JAVA_SHORT, 4, state.block.toShort())
            to.set(JAVA_SHORT, 6, shapes.indexOf(state.collisionShape).toShort())
            to.set(JAVA_SHORT, 8, shapes.indexOf(state.outlineShape).toShort())
            to.set(JAVA_SHORT, 10, state.toggled.toShort())
            to.set(JAVA_SHORT, 12, state.flags.fold(0) { bits, flag -> bits or (1 shl flag.ordinal) }.toShort())
            to.set(JAVA_BYTE, 14, state.fluid.type.ordinal.toByte())
            to.set(JAVA_BYTE, 15, state.fluid.amount.toByte())
            to.set(JAVA_BYTE, 16, if (state.fluid.isSource) 1 else 0)
            to.set(JAVA_BYTE, 17, state.sturdyFaces.fold(0) { bits, face -> bits or (1 shl face.ordinal) }.toByte())
            to.set(JAVA_BYTE, 18, (state.facing?.ordinal ?: NO_FACING).toByte())
        }
    }
}

/**
 * The registry of a game, made by [make] once; a game it cannot be made for is not tried again.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class BlockRegistries(private val make: () -> BlockRegistry) {

    private var tags: Any? = null
    private var failure: Exception? = null

    @Volatile
    private var registry: BlockRegistry? = null

    /**
     * The registry made last, without waiting for one in the making.
     */
    public val last: BlockRegistry? get() = registry

    /**
     * The registry for [tags], which decide some of it.
     */
    @Synchronized
    public fun registry(tags: Any? = null): BlockRegistry {
        if (tags != this.tags) {
            registry = null
            failure = null
            this.tags = tags
        }
        failure?.let { throw it }
        return registry ?: try {
            make().also { registry = it }
        } catch (e: Exception) {
            failure = e
            throw e
        }
    }
}
