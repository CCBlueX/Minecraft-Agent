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
package net.ccbluex.agent.skills.build

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import it.unimi.dsi.fastutil.longs.LongSet
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.count
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.BedPart
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.DoubleBlockHalf
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * Builds [blocks] bottom up, nearest first, with blocks from the inventory, taking more from the [supplies] chests
 * when it runs out. Each is placed sneaking, from a side where it comes out facing as wanted, then clicked until a
 * trapdoor or gate is open, a repeater has its delay and a comparator its mode; liquids and waterlogged blocks are
 * poured from buckets. Blocks already right stay, and with [canBreak] wrong ones are dug out first. Piston heads,
 * upper halves and flowing liquids are left to the blocks they come from. A block with nothing to place it against
 * waits for its neighbours, an observer for the block it watches, and a liquid for the blocks beside and under it;
 * one that failed three times is given up. Where no face shows from the ground, the player pillars up on a spare
 * block it carries, takes one back when it has none left, and digs them all out at the end.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.build(
    blocks: Map<BlockPos, BlockState>,
    canBreak: Boolean = false,
    supplies: Collection<BlockPos> = emptyList(),
): BuildResult {
    val options = navigator.options
    val reserved = LongOpenHashSet(blocks.size).apply {
        blocks.forEach { (pos, state) ->
            add(pos.asLong())
            if (state.`is`(Blocks.PISTON) || state.`is`(Blocks.STICKY_PISTON)) {
                add(pos.relative(state.getValue(BlockStateProperties.FACING)).asLong())
            }
        }
    }
    navigator.options = options.copy(reserved = reserved)
    try {
        return buildBlocks(blocks, reserved, canBreak, supplies)
    } finally {
        navigator.options = options
    }
}

private suspend fun Agent.buildBlocks(
    blocks: Map<BlockPos, BlockState>,
    reserved: LongSet,
    canBreak: Boolean,
    supplies: Collection<BlockPos>,
): BuildResult {
    if (blocks.isEmpty()) return BuildResult(emptyMap(), emptySet(), false)
    return BuildSession(this, blocks, reserved, canBreak, supplies).run()
}

/**
 * Whether [state] comes about from another block of the build rather than being placed: the head of a piston, the
 * upper half of a plant or door, the head of a bed, a flowing liquid.
 *
 * @agent claude-opus-5-5
 */
internal fun follows(state: BlockState): Boolean =
    !state.isAir && state.block.asItem() == Items.AIR && !(isLiquid(state) && state.fluidState.isSource) ||
        state.getOptionalValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER ||
        state.getOptionalValue(BlockStateProperties.BED_PART) == BedPart.HEAD

/**
 * Whether [state] is water or lava itself rather than a block that holds it.
 *
 * @agent claude-opus-5-5
 */
internal fun isLiquid(state: BlockState): Boolean = state.`is`(Blocks.WATER) || state.`is`(Blocks.LAVA)

/**
 * The item building [state] at [pos] takes next: the block, the bucket of a liquid or of the water a placed block
 * still lacks; null when only clicks on the placed block are left.
 *
 * @agent claude-opus-5-5
 */
internal fun Agent.itemFor(pos: BlockPos, state: BlockState): Item? {
    val fluid = state.fluidState.type
    if (isLiquid(state)) return if (fluid == Fluid.LAVA) Items.LAVA_BUCKET else Items.WATER_BUCKET
    val actual = body.level.getBlockState(pos)
    if (!isPlaced(body.level, pos, actual, state)) return state.block.asItem().takeIf { it != Items.AIR }
    if (actual.usedValues != state.usedValues) return null
    return Items.WATER_BUCKET.takeIf { fluid == Fluid.WATER }
}

internal fun Agent.isCarried(item: Item): Boolean = body.player.inventory.slotOf(ItemMatch.of(item)) >= 0

/**
 * Whether [state] is not at [pos] yet and can be built now: what is there is that block, needing only a click or
 * water, or it may be dug or replaced and a neighbour is there to place it against.
 *
 * @agent claude-opus-5-5
 */
internal fun Agent.canBuild(pos: BlockPos, state: BlockState, canBreak: Boolean): Boolean {
    val level = body.level
    val actual = level.getBlockState(pos)
    return when {
        isBuilt(level, pos, state) -> false
        isPlaced(level, pos, actual, state) -> true
        !actual.canBeReplaced() && !canBreak -> false
        state.isAir -> true
        else -> Direction.entries.any { side ->
            !level.getBlockState(pos.relative(side)).getCollisionShape(level, pos.relative(side)).isEmpty
        }
    }
}

/**
 * Whether [state] at [pos] goes before what is left of [wanted] around it: an observer once the block it watches
 * stands, as that block coming later would make it pulse; a liquid, or water into a placed block, once the blocks
 * beside and under it stand, so it flows nowhere else; any other block not over a liquid or a block still to fill
 * with water, whose cell it would close.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun isReady(level: BlockGetter, wanted: Map<BlockPos, BlockState>, pos: BlockPos, state: BlockState): Boolean {
    fun stands(at: BlockPos) = wanted[at]?.let { isLiquid(it) || isBuilt(level, at, it) } != false
    if (isLiquid(state)) return Direction.entries.all { it == Direction.UP || stands(pos.relative(it)) }
    val actual = level.getBlockState(pos)
    return when {
        isPlaced(level, pos, actual, state) ->
            actual.usedValues != state.usedValues || Direction.entries.all {
                it == Direction.UP ||
                    wanted[pos.relative(it)]?.`is`(Blocks.OBSERVER) == true ||
                    stands(pos.relative(it))
            }
        wanted[pos.below()]?.let { !it.fluidState.isEmpty && !isBuilt(level, pos.below(), it) } == true -> false
        state.`is`(Blocks.OBSERVER) -> {
            val watched = pos.relative(state.getValue(BlockStateProperties.FACING))
            wanted[watched]?.let { isBuilt(level, watched, it) } != false
        }
        else -> true
    }
}

/**
 * Right-clicks the placed block at [pos] until it is open, delayed or in the mode [wanted] has; false when a click
 * changed nothing.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Agent.use(pos: BlockPos, wanted: BlockState): Boolean {
    val level = body.level
    repeat(4) {
        val state = level.getBlockState(pos)
        if (state.usedValues == wanted.usedValues) return true
        if (!useBlock(pos) { level.getBlockState(pos) !== state }) return false
    }
    return level.getBlockState(pos).usedValues == wanted.usedValues
}

/**
 * The items [left] needs beyond those carried.
 *
 * @agent claude-opus-5-5
 */
internal fun Agent.missing(left: Map<BlockPos, BlockState>): Map<Item, Int> {
    val inventory = body.player.inventory
    return left.mapNotNull { (pos, state) -> itemFor(pos, state) }.groupingBy { it }.eachCount()
        .mapValues { (item, count) -> count - inventory.count(ItemMatch.of(item)) }
        .filterValues { it > 0 }
}
