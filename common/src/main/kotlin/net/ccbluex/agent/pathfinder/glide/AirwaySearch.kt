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

package net.ccbluex.agent.pathfinder.glide

import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap
import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.pathfinder.flight.Route
import net.ccbluex.agent.pathfinder.route.AStarSearch
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.StageDestination
import net.ccbluex.agent.pathfinder.route.WeightedEdge
import net.ccbluex.agent.pathfinder.route.simplifyPath
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.terrain.isDryClear
import net.ccbluex.agent.pathfinder.terrain.isHarmless
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds a way for a glide through open space from the feet at [start] to [goal]: an A* over the blocks where the
 * fall-flying body fits with [clearance] blocks to spare on every side, preferring room around it and shunning
 * climbs, its corners cut where a line keeps more room. Ends of a stage also lie next to blocks not loaded yet.
 *
 * @agent claude-opus-5-5
 */
@InternalAgentApi
public class AirwaySearch(
    private val terrain: Terrain,
    private val start: Vec3,
    private val goal: Destination,
    private val clearance: Double,
    limits: Limits,
) : AStarSearch<BlockPos, Route>(limits) {

    private val startNode = node(start)
    private val open = Long2BooleanOpenHashMap()
    private val roomy = Long2BooleanOpenHashMap()
    private val stageDistance = goal.distance(feetBlock(node(start))) - MIN_PROGRESS
    private val edgeReach = ceil(clearance).toInt() + 2

    override fun preview(): List<Vec3>? = search?.closestPath()?.nodes?.map(::point)

    override fun begin(): Outcome<Route> {
        val node = node(start)
        if (goal.isGoal(feetBlock(node))) {
            return Outcome.AlreadyThere
        }

        val end = goal.ends.firstOrNull { goal.isGoal(BlockPos.containing(it)) && isClearLine(start, it, clearance) }
        if (end != null) {
            return Outcome.Found(Route(start, listOf(start, end), canReach = true))
        }
        return searchFrom(node)
    }

    override fun isGoal(node: BlockPos): Boolean {
        val feet = feetBlock(node)
        return goal.isGoal(feet) || goal is StageDestination && isNextToUnknown(node) &&
            goal.distance(feet) <= stageDistance
    }

    /**
     * @agent gemini-4-neon
     */
    override fun neighbors(node: BlockPos): Iterable<WeightedEdge<BlockPos>> {
        val edges = ArrayList<WeightedEdge<BlockPos>>(NEIGHBORS)
        for (dx in -1..1) {
            for (dy in -1..1) {
                for (dz in -1..1) {
                    edgeTo(node, dx, dy, dz)?.let { edges += it }
                }
            }
        }
        return edges
    }

    private fun edgeTo(node: BlockPos, dx: Int, dy: Int, dz: Int): WeightedEdge<BlockPos>? {
        if (dx == 0 && dy == 0 && dz == 0 || !canMove(node, dx, dy, dz)) {
            return null
        }

        val to = node.offset(dx, dy, dz)
        var cost = sqrt((dx * dx + dy * dy + dz * dz).toDouble())
        if (dy > 0) {
            cost *= CLIMB_FACTOR
        }
        if (!isRoomy(to.x, to.y, to.z)) {
            cost += TIGHT_COST
        }
        return WeightedEdge(to, cost)
    }

    override fun heuristic(node: BlockPos): Double = goal.distance(feetBlock(node)) * HEURISTIC_WEIGHT

    override fun route(nodes: List<BlockPos>): Outcome<Route> = Outcome.Found(path(nodes, canReach = true))

    override fun closestOr(failure: Failure): Outcome<Route> {
        val nodes = closestNodes { goal.distance(feetBlock(it)) } ?: return Outcome.Failed(failure)
        return Outcome.Found(path(nodes, canReach = false))
    }

    /**
     * @agent gemini-4-neon
     */
    private fun path(nodes: List<BlockPos>, canReach: Boolean): Route {
        val points = ArrayList<Vec3>(nodes.size)
        points += start
        for (index in 1 until nodes.size) {
            points += point(nodes[index])
        }
        val simplified = simplifyPath(points) { from, to -> isClearLine(from, to, clearance + LINE_ROOM) }
        return Route(start, simplified, canReach)
    }

    /**
     * Whether the body flies straight from the feet at [from] to [to] with [margin] blocks to spare, and brushes past
     * nothing that hurts.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    private fun isClearLine(from: Vec3, to: Vec3, margin: Double): Boolean {
        val delta = to.subtract(from)
        val samples = max(1, ceil(delta.length() / LINE_SPACING).toInt())
        val step = delta.scale(1.0 / samples)
        for (sample in 0..samples) {
            val feet = from.fma(sample.toDouble() / samples, delta)
            if (!terrain.isDryClear(box(feet, margin)) ||
                sample < samples && !terrain.isHarmless(box(feet, 0.0).expandTowards(step))) {
                return false
            }
        }
        return true
    }

    private fun canMove(node: BlockPos, dx: Int, dy: Int, dz: Int): Boolean {
        for (x in minOf(0, dx)..maxOf(0, dx)) {
            for (y in minOf(0, dy)..maxOf(0, dy)) {
                for (z in minOf(0, dz)..maxOf(0, dz)) {
                    if ((x != 0 || y != 0 || z != 0) && !isOpen(node.x + x, node.y + y, node.z + z)) {
                        return false
                    }
                }
            }
        }
        return true
    }

    private fun isOpen(x: Int, y: Int, z: Int): Boolean {
        val key = BlockPos.asLong(x, y, z)
        if (open.containsKey(key)) {
            return open.get(key)
        }
        val fromStart = maxOf(abs(x - startNode.x), abs(y - startNode.y), abs(z - startNode.z))
        val margin = minOf(clearance, (fromStart - 1).coerceAtLeast(0) * ESCAPE_ROOM)
        return terrain.isDryClear(nodeBox(x, y, z, margin)).also { open.put(key, it) }
    }

    private fun isRoomy(x: Int, y: Int, z: Int): Boolean {
        val key = BlockPos.asLong(x, y, z)
        if (roomy.containsKey(key)) {
            return roomy.get(key)
        }
        return terrain.isDryClear(nodeBox(x, y, z, clearance + ROOM)).also { roomy.put(key, it) }
    }

    private fun isNextToUnknown(node: BlockPos): Boolean {
        val y = feetBlock(node).y
        return !terrain.isKnown(node.x + edgeReach, y, node.z) || !terrain.isKnown(node.x - edgeReach, y, node.z) ||
            !terrain.isKnown(node.x, y, node.z + edgeReach) || !terrain.isKnown(node.x, y, node.z - edgeReach)
    }

    /**
     * The node whose body box, [clearance] included, has its bottom in the block of [feet] lowered by [clearance].
     */
    private fun node(feet: Vec3) = BlockPos.containing(feet.x, feet.y - clearance, feet.z)

    private fun feetBlock(node: BlockPos) = BlockPos(node.x, Mth.floor(node.y + clearance), node.z)

    private fun point(node: BlockPos) = Vec3(node.x + 0.5, node.y + clearance, node.z + 0.5)

    private fun nodeBox(x: Int, y: Int, z: Int, margin: Double) = box(Vec3(x + 0.5, y + clearance, z + 0.5), margin)

    private fun box(feet: Vec3, margin: Double) = Passage.box(feet, margin)

    @InternalAgentApi
    public companion object {
        /**
         * Width and height of the fall-flying body.
         */
        public const val BODY_SIZE: Double = 0.6

        private const val NEIGHBORS = 26
        private const val MIN_PROGRESS = 2.0
        private const val CLIMB_FACTOR = 4.0

        /**
         * Extra room around the body the route prefers, and what a node without it costs more.
         */
        private const val ROOM = 1.5
        private const val TIGHT_COST = 1.0

        /**
         * Extra room cut corners keep beyond the clearance.
         */
        private const val LINE_ROOM = 0.5
        private const val LINE_SPACING = 0.5
        private const val HEURISTIC_WEIGHT = 1.5

        /**
         * Clearance gained per block away from the start, for starts closer to blocks than the clearance.
         */
        private const val ESCAPE_ROOM = 0.25
    }

}
