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

package net.ccbluex.agent.skills.stronghold

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks

private const val DEAD_END_MAX_DEPTH = 4
private const val CORRIDOR_RUN_MAX_STEPS = 18
private const val LIVE_SCAN_RADIUS = 20
private const val LIVE_SCAN_DEPTH = 10

/**
 * Branch generation order of Java Edition `StrongholdPieces$FiveCrossing` (`addChildren` order): straight forward
 * carries the highest stronghold portal-room branch priority, followed by left-low, left-high, right-low, and
 * right-high exits.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class FiveCrossingBranch {
    FORWARD,
    LEFT_LOW,
    LEFT_HIGH,
    RIGHT_LOW,
    RIGHT_HIGH,
}

/**
 * One prioritized stronghold corridor branch returned by [StrongholdNavigation.rankedBranches].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StrongholdBranch(
    public val pos: BlockPos,
    public val direction: Direction,
    public val branch: FiveCrossingBranch,
    public val score: Double,
)

/**
 * Pure Java Edition stronghold `FiveCrossing` branch-ordering, dead-end pruning, and corridor-run collapsing helpers
 * backing weighted depth-first portal room search.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object StrongholdNavigation {

    /**
     * Ordered horizontal/vertical branch directions matching `StrongholdPieces$FiveCrossing.addChildren` for a room
     * entered along [facing]: `forward -> leftLow -> leftHigh -> rightLow -> rightHigh`.
     */
    @JvmStatic
    public fun branchOrder(facing: Direction): List<Pair<Direction, FiveCrossingBranch>> {
        val left = facing.getCounterClockWise()
        val right = facing.getClockWise()
        return listOf(
            facing to FiveCrossingBranch.FORWARD,
            left to FiveCrossingBranch.LEFT_LOW,
            left to FiveCrossingBranch.LEFT_HIGH,
            right to FiveCrossingBranch.RIGHT_LOW,
            right to FiveCrossingBranch.RIGHT_HIGH,
        )
    }

    /**
     * Whether walking along [dir] from [start] enters a short dead-end alcove (`<= probeDistance` blocks deep) with no
     * continuing corridor, side doorway, stairs, iron door, or portal frame.
     */
    @JvmStatic
    @JvmOverloads
    public fun isDeadEnd(
        level: BlockGetter,
        start: BlockPos,
        dir: Direction,
        probeDistance: Int = DEAD_END_MAX_DEPTH,
    ): Boolean {
        val left = dir.getCounterClockWise()
        val right = dir.getClockWise()
        var cursor = start
        for (step in 1..probeDistance) {
            val next = findWalkableInColumn(level, cursor.relative(dir)) ?: return true
            if (hasPortalOrDoorClue(level, next)) return false
            val hasSideExit = isOpenSideCorridor(level, next, left) || isOpenSideCorridor(level, next, right)
            if (step >= 2 && hasSideExit) return false
            cursor = next
        }
        return false
    }

    private fun isOpenSideCorridor(level: BlockGetter, pos: BlockPos, side: Direction): Boolean =
        findWalkableInColumn(level, pos.relative(side)) != null &&
            findWalkableInColumn(level, pos.relative(side, 2)) != null

    /**
     * Collapses an unobstructed straight corridor run from [start] along [dir] up to [maxDistance] blocks, stopping
     * early at the first junction, doorway, or portal-frame clue so DFS does not stop every few blocks.
     */
    @JvmStatic
    @JvmOverloads
    public fun advanceCorridorRun(
        level: BlockGetter,
        start: BlockPos,
        dir: Direction,
        minStep: Int = 5,
        maxDistance: Int = CORRIDOR_RUN_MAX_STEPS,
    ): BlockPos? {
        val left = dir.getCounterClockWise()
        val right = dir.getClockWise()
        var current = start
        var moved = 0
        for (step in 1..maxDistance) {
            val next = findWalkableInColumn(level, current.relative(dir)) ?: break
            current = next
            moved = step
            if (step >= minStep) {
                val junction = findWalkableInColumn(level, next.relative(left)) != null ||
                    findWalkableInColumn(level, next.relative(right)) != null
                if (junction || hasPortalOrDoorClue(level, next)) break
            }
        }
        return current.takeIf { moved >= 2 }
    }

    /**
     * Ranks reachable stronghold corridor branches from [center] oriented along [facing] in `FiveCrossing` DFS order,
     * pruning short dead ends and preferring stone-brick corridors and portal-room clues.
     */
    @JvmStatic
    @JvmOverloads
    public fun rankedBranches(
        level: BlockGetter,
        center: BlockPos,
        facing: Direction,
        stepSize: Int = 5,
    ): List<StrongholdBranch> {
        val seenTargets = HashSet<BlockPos>()
        return branchOrder(facing)
            .mapIndexedNotNull { index, (dir, branch) ->
                evaluateBranchCandidate(level, center, dir, branch, index, stepSize, seenTargets)
            }
            .sortedBy { it.score }
    }

    private fun evaluateBranchCandidate(
        level: BlockGetter,
        center: BlockPos,
        dir: Direction,
        branch: FiveCrossingBranch,
        index: Int,
        stepSize: Int,
        seenTargets: MutableSet<BlockPos>,
    ): StrongholdBranch? {
        val isUpper = branch == FiveCrossingBranch.LEFT_HIGH || branch == FiveCrossingBranch.RIGHT_HIGH
        val candidate = if (isUpper) {
            findWalkableInColumn(level, center.relative(dir, stepSize).above(stepSize))
        } else if (!isDeadEnd(level, center, dir)) {
            advanceCorridorRun(level, center, dir, minStep = stepSize)
        } else {
            null
        }
        val seed = candidate ?: return null
        if (!seenTargets.add(seed)) return null
        val clueBonus = if (hasPortalOrDoorClue(level, seed)) -4.0 else 0.0
        val brickBonus = if (StrongholdBlocks.detectStronghold(level, seed, 3, 2) != null) -1.5 else 2.0
        return StrongholdBranch(seed, dir, branch, index + clueBonus + brickBonus)
    }

    internal fun findWalkableInColumn(level: BlockGetter, probe: BlockPos): BlockPos? {
        for (dy in listOf(0, 1, -1, 2, -2)) {
            val pos = probe.above(dy)
            val floor = pos.below()
            val floorOk = level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP) &&
                level.getFluidState(floor).isEmpty
            val bodyOk = level.getBlockState(pos).getCollisionShape(level, pos).isEmpty &&
                level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty &&
                level.getFluidState(pos).isEmpty
            if (floorOk && bodyOk) return pos
        }
        return null
    }

    private fun hasPortalOrDoorClue(level: BlockGetter, pos: BlockPos): Boolean {
        for (dx in -2..2) {
            for (dz in -2..2) {
                for (dy in -1..2) {
                    val state = level.getBlockState(pos.offset(dx, dy, dz))
                    if (state.`is`(Blocks.END_PORTAL_FRAME) || state.`is`(Blocks.SPAWNER) ||
                        state.`is`(Blocks.IRON_DOOR)
                    ) {
                        return true
                    }
                }
            }
        }
        return false
    }
}

private data class StrongholdDfsNode(val pos: BlockPos, val facing: Direction)

/**
 * Walks stronghold corridors in `FiveCrossing` branch-priority DFS order with dead-end pruning and live portal scans.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.searchStrongholdWeightedDfs(
    maxVisited: Int,
    stepSize: Int,
    timeoutTicks: Int,
): EndPortalRoom? {
    findEndPortalRoom(radius = 24, depth = LIVE_SCAN_DEPTH)?.let { return it }
    val startTick = ticks
    val origin = body.player.blockPosition()
    val initialFacing = initialCorridorFacing(origin)
    val visited = HashSet<BlockPos>().apply { add(quantizeCell(origin, stepSize)) }
    val stack = ArrayDeque<StrongholdDfsNode>().apply { addLast(StrongholdDfsNode(origin, initialFacing)) }
    var explored = 0
    while (stack.isNotEmpty() && explored < maxVisited && body.player.isAlive && ticks - startTick < timeoutTicks) {
        val current = stack.removeLast()
        explored++
        if (current.pos.distSqr(body.player.blockPosition()) > 9.0) {
            walkStrongholdWithLiveScan(current.pos)?.let { return it }
        }
        findEndPortalRoom(radius = LIVE_SCAN_RADIUS, depth = LIVE_SCAN_DEPTH)?.let { return it }
        val branches = StrongholdNavigation.rankedBranches(body.level, current.pos, current.facing, stepSize)
        val fallbacks = oppositeFallbackBranch(current, stepSize)
        for (branch in (branches + fallbacks).asReversed()) {
            if (visited.add(quantizeCell(branch.pos, stepSize))) {
                stack.addLast(StrongholdDfsNode(branch.pos, branch.direction))
            }
        }
    }
    return findEndPortalRoom(radius = 24, depth = LIVE_SCAN_DEPTH)
}

@OptIn(ExperimentalAgentApi::class)
private fun Agent.initialCorridorFacing(origin: BlockPos): Direction {
    val open = Direction.Plane.HORIZONTAL.filter { dir ->
        !StrongholdNavigation.isDeadEnd(body.level, origin, dir)
    }
    return open.maxByOrNull { dir ->
        val runEnd = StrongholdNavigation.advanceCorridorRun(body.level, origin, dir) ?: origin
        runEnd.distSqr(origin)
    } ?: cardinalFacing(body.player.yRot)
}

@OptIn(ExperimentalAgentApi::class)
private fun Agent.oppositeFallbackBranch(node: StrongholdDfsNode, stepSize: Int): List<StrongholdBranch> {
    val back = node.facing.opposite
    if (StrongholdNavigation.isDeadEnd(body.level, node.pos, back)) return emptyList()
    val target = StrongholdNavigation.advanceCorridorRun(body.level, node.pos, back, minStep = stepSize)
        ?: return emptyList()
    return listOf(StrongholdBranch(target, back, FiveCrossingBranch.RIGHT_HIGH, 10.0))
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.walkStrongholdWithLiveScan(target: BlockPos): EndPortalRoom? {
    var ending: Ending? = null
    var spotted: EndPortalRoom? = null
    navigator.moveTo(Vec3.atBottomCenterOf(target), 2.5) { ending = it }
    try {
        tickUntil { elapsed ->
            if (!body.player.isAlive || elapsed >= 220) return@tickUntil true
            if (elapsed % 4 == 0) {
                spotted = findEndPortalRoom(radius = LIVE_SCAN_RADIUS, depth = LIVE_SCAN_DEPTH)
                if (spotted != null) return@tickUntil true
            }
            ending != null
        }
    } finally {
        navigator.stop()
    }
    return spotted
}

private fun cardinalFacing(yRot: Float): Direction {
    val wrapped = ((yRot % 360f) + 360f) % 360f
    return when {
        wrapped < 45f || wrapped >= 315f -> Direction.SOUTH
        wrapped < 135f -> Direction.WEST
        wrapped < 225f -> Direction.NORTH
        else -> Direction.EAST
    }
}

private fun quantizeCell(pos: BlockPos, step: Int): BlockPos {
    val s = step.coerceAtLeast(3)
    return BlockPos(Math.floorDiv(pos.x, s) * s, Math.floorDiv(pos.y, 4) * 4, Math.floorDiv(pos.z, s) * s)
}
