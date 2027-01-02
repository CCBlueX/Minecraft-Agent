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

import it.unimi.dsi.fastutil.longs.LongSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Items

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class BuildSession(
    private val agent: Agent,
    private val blocks: Map<BlockPos, BlockState>,
    reserved: LongSet,
    private val canBreak: Boolean,
    supplies: Collection<BlockPos>,
) {
    private val level = agent.body.level
    private val tries = HashMap<BlockPos, Int>()
    private val steps = HashMap<BlockPos, Int>()
    private val waiting = HashSet<BlockPos>()
    private val scaffold = Scaffold(agent, blocks, reserved)
    private val stock = Supplies(agent, supplies, scaffold)
    private val wanted = blocks.filterValues { !follows(it) }

    /**
     * The cells whose water would be gone at once.
     */
    private val dry = wanted
        .filter { (pos, state) -> state.fluidState.type == Fluid.WATER && level.environment(pos).waterEvaporates }.keys
    private val shutting = HashMap<BlockPos, BlockPos>()
    private val propped = HashSet<BlockPos>()
    private val faceless = HashSet<BlockPos>()
    private var cleared = false
    private val min = BlockPos(
        blocks.keys.minOf { it.x } - 4,
        blocks.keys.minOf { it.y },
        blocks.keys.minOf { it.z } - 4,
    )
    private val max = BlockPos(
        blocks.keys.maxOf { it.x } + 4,
        blocks.keys.maxOf { it.y } + 3,
        blocks.keys.maxOf { it.z } + 4,
    )
    private val before = standing().toHashSet()

    private fun isGivenUp(pos: BlockPos): Boolean =
        tries.getOrDefault(pos, 0) >= 3 || steps.getOrDefault(pos, 0) >= 8 ||
            pos in dry && agent.itemFor(pos, wanted.getValue(pos)) == Items.WATER_BUCKET

    private fun standing(): List<BlockPos> = BlockPos.betweenClosed(min, max).mapNotNull { pos ->
        pos.takeIf { !level.getBlockState(it).canBeReplaced() }?.immutable()
    }

    private fun isShutting(pos: BlockPos): Boolean = shutting[pos]?.let { other ->
        !isGivenUp(other) && wanted[other]?.let { !isBuilt(level, other, it) } == true
    } == true

    private fun orderComparator(): Comparator<Map.Entry<BlockPos, BlockState>> {
        val player = agent.body.player.position()
        fun unbuiltNeighbours(pos: BlockPos) = Direction.Plane.HORIZONTAL.count { side ->
            wanted[pos.relative(side)]?.let { !isBuilt(level, pos.relative(side), it) } == true
        }
        return compareBy(
            { it.key.y },
            { -unbuiltNeighbours(it.key) },
            { it.key.distToCenterSqr(player) },
        )
    }

    suspend fun run(): BuildResult {
        while (agent.body.player.isAlive) {
            if (!step()) break
        }
        scaffold.props.clear()
        scaffold.placed += standing().filter { it !in before && it !in blocks }
        scaffold.clear()
        val left = wanted.filter { (pos, state) -> !isBuilt(level, pos, state) }
        return BuildResult(agent.missing(left), left.keys, left.keys.any { it in scaffold.lacking })
    }

    private suspend fun step(): Boolean {
        if (agent.body.containerMenu != null) agent.body.closeContainer()
        val order = orderComparator()
        val next = nextTarget(order) ?: return handleNoNext(order)
        val (pos, state) = next
        if (!propLowestBefore(pos) && ensureItemCarried(pos, state, order)) {
            val actual = level.getBlockState(pos)
            val isLiquid = isLiquid(state)
            if (preparePlacement(pos, state, isLiquid, actual)) {
                executeStep(pos, state, isLiquid, actual)
            }
        }
        return true
    }

    private fun nextTarget(order: Comparator<Map.Entry<BlockPos, BlockState>>): Map.Entry<BlockPos, BlockState>? {
        val open = wanted.entries
            .filter { (pos, state) ->
                pos !in waiting && !isGivenUp(pos) && agent.canBuild(pos, state, canBreak || scaffold.isOwn(pos)) &&
                    !holdsPendingProp(pos)
            }
            .filter { (pos, state) ->
                agent.itemFor(pos, state)?.let { agent.isCarried(it) || stock.mayHave(it) } != false
            }
        val free = open.filter { !isShutting(it.key) }.ifEmpty { open }
        val ready = free.filter { (pos, state) -> isReady(level, wanted, pos, state) }
            .ifEmpty { free.filter { !isLiquid(it.value) } }
        return ready.minWithOrNull(order)
    }

    private fun holdsPendingProp(pos: BlockPos): Boolean {
        val held = scaffold.props[pos] ?: return false
        return !isGivenUp(held) && wanted[held]?.let { !isBuilt(level, held, it) } == true
    }

    private suspend fun handleNoNext(order: Comparator<Map.Entry<BlockPos, BlockState>>): Boolean {
        if (!cleared && scaffold.placed.isNotEmpty()) {
            cleared = true
            val unfinished = wanted.keys.filter { !isGivenUp(it) && !isBuilt(level, it, wanted.getValue(it)) }
            scaffold.clear(around = unfinished)
            waiting.clear()
            return true
        }
        val held = wanted.entries
            .filter { (pos, state) -> canPropCell(pos, state) }
            .sortedWith(order)
            .firstOrNull { propped += it.key; scaffold.prop(it.key) }
        if (held == null) return false
        waiting.clear()
        return true
    }

    private fun canPropCell(pos: BlockPos, state: BlockState): Boolean =
        pos !in propped && !isLiquid(state) && !state.isAir && level.getBlockState(pos).canBeReplaced() &&
            !isGivenUp(pos) && agent.itemFor(pos, state)?.let { agent.isCarried(it) || stock.mayHave(it) } != false

    private suspend fun propLowestBefore(pos: BlockPos): Boolean {
        val low = wanted.entries.asSequence()
            .filter { (cell, wants) -> needsPriorityProp(cell, wants) }
            .minWithOrNull(
                compareBy(
                    { it.key.y },
                    { !it.value.isCollisionShapeFullBlock(level, it.key) },
                    { it.key.distManhattan(pos) != 1 },
                ),
            )?.key ?: return false
        val isReadyForProp = scaffold.hasSpare() && (pos.y > low.y || pos == scaffold.propCell(low)) &&
            !agent.hasClick(low, wanted.getValue(low), scaffold)
        if (!isReadyForProp) return false
        propped += low
        if (!scaffold.prop(low)) return false
        waiting.clear()
        return true
    }

    private fun needsPriorityProp(cell: BlockPos, wants: BlockState): Boolean {
        if (cell in propped || isLiquid(wants) || wants.isAir || isGivenUp(cell)) return false
        if (!level.getBlockState(cell).canBeReplaced() || scaffold.propCell(cell) == null) return false
        return cell in faceless || Direction.entries.none { side ->
            val neighbour = cell.relative(side)
            !level.getBlockState(neighbour).getCollisionShape(level, neighbour).isEmpty
        }
    }

    private suspend fun ensureItemCarried(
        pos: BlockPos,
        state: BlockState,
        order: Comparator<Map.Entry<BlockPos, BlockState>>,
    ): Boolean {
        val item = agent.itemFor(pos, state) ?: return true
        if (agent.isCarried(item)) return true
        val left = wanted.entries.filter { !isBuilt(level, it.key, it.value) }.sortedWith(order)
        stock.restock(item, left.mapNotNull { agent.itemFor(it.key, it.value) })
        return false
    }

    private fun preparePlacement(pos: BlockPos, state: BlockState, isLiquid: Boolean, actual: BlockState): Boolean {
        val toPlace = !isLiquid && !state.isAir && actual.canBeReplaced() && !isPlaced(level, pos, actual, state)
        if (!toPlace) return true
        if (!agent.hasClick(pos, state, scaffold)) {
            waiting += pos
            faceless += pos
            return false
        }
        val shut = if (pos in shutting) null else findShutter(pos, state)
        if (shut != null) shutting[pos] = shut
        return shut == null
    }

    private fun findShutter(pos: BlockPos, state: BlockState): BlockPos? {
        fun isMissing(other: BlockPos) = wanted[other]?.let { wants ->
            !isLiquid(wants) && !wants.isAir && !isPlaced(level, other, level.getBlockState(other), wants)
        } == true
        val head = if (state.`is`(Blocks.PISTON) || state.`is`(Blocks.STICKY_PISTON)) {
            pos.relative(state.getValue(BlockStateProperties.FACING)).takeIf { blocks[it]?.let(::follows) == true }
        } else {
            null
        }
        val sideShut = around(pos).firstOrNull { other ->
            isMissing(other) && agent.wouldShut(pos, other, wanted.getValue(other), scaffold)
        }
        if (sideShut != null) return sideShut
        return head?.let { cell ->
            Direction.Plane.HORIZONTAL.map(cell::relative).firstOrNull { other -> other != pos && isMissing(other) }
        }
    }

    private suspend fun executeStep(pos: BlockPos, state: BlockState, isLiquid: Boolean, actual: BlockState) {
        steps.merge(pos, 1, Int::plus)
        val done = when {
            isLiquid -> (actual.canBeReplaced() || agent.dig(pos, forDrops = false)) &&
                agent.pour(pos, state, scaffold)
            isPlaced(level, pos, actual, state) -> if (actual.usedValues != state.usedValues) {
                agent.use(pos, state)
            } else {
                agent.pour(pos, state, scaffold)
            }
            !actual.canBeReplaced() && !agent.dig(pos, forDrops = false) -> false
            else -> state.isAir || agent.place(pos, state, scaffold)
        }
        if (done) {
            waiting.clear()
            cleared = false
            return
        }
        tries.merge(pos, 1, Int::plus)
        waiting += pos
        val now = level.getBlockState(pos)
        if (actual.canBeReplaced() && now.block == state.block && !isPlaced(level, pos, now, state)) {
            scaffold.take(pos)
        }
    }
}

private fun around(pos: BlockPos): Sequence<BlockPos> = (-1..1).asSequence()
    .flatMap { x -> (-1..1).flatMap { y -> (-1..1).map { z -> pos.offset(x, y, z) } } }
    .filter { it != pos }
