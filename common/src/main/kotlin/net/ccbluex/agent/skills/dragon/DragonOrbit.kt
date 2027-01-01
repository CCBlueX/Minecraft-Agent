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

package net.ccbluex.agent.skills.dragon

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.AreaEffectCloud
import net.ccbluex.agent.world.entity.EnderDragon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val OUTER_RING_COUNT = 12
private const val MIDDLE_RING_COUNT = 8
private const val INNER_RING_COUNT = 4
private const val OUTER_RADIUS = 60.0
private const val MIDDLE_RADIUS = 40.0
private const val INNER_RADIUS = 20.0
private const val DEFAULT_ORBIT_Y = 73
private const val DRAGON_CRUISE_SPEED = 0.72

/**
 * One waypoint in Minecraft 26.3's 24-node Ender Dragon flight graph: [index] in `0..23`, world [pos], and [ring]
 * (`0` = outer 60-block circle, `1` = middle 40-block obsidian pillar ring, `2` = inner 20-block circle).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class OrbitNode(
    public val index: Int,
    public val pos: BlockPos,
    public val ring: Int,
)

/**
 * Ranked obsidian pillar candidate for autonomous zero-cycle bed bombing: its bed/shield [site], pillar cap [height],
 * whether iron bars surround the top ([hasCage]), closest 24-node [orbitNodeIndex], predicted dragon arrival
 * [etaTicks], and combined priority [score] (lower is better).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PillarCandidate(
    public val site: PillarZeroCycleSite,
    public val height: Int,
    public val hasCage: Boolean,
    public val orbitNodeIndex: Int,
    public val etaTicks: Int,
    public val score: Double,
)

/**
 * Models Minecraft 26.3's 24-node `EnderDragon` holding-pattern path graph, orbit direction, pillar arrival ETAs,
 * `EndSpike` zero-cycle pillar selection, and `AreaEffectCloud` dragon-breath hazard avoidance.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object DragonOrbit {

    /**
     * Exact 24-node adjacency bitmasks from Minecraft 26.3 `EnderDragon.findClosestNode()`.
     */
    @JvmField
    public val NODE_ADJACENCY: IntArray = intArrayOf(
        6146, 8197, 8202, 16404, 32808, 32848, 65696, 131392,
        131712, 263424, 526848, 525313, 1581057, 3166214, 2138120, 6373424,
        4358208, 12910976, 9044480, 9706496, 15216640, 13688832, 11763712, 8257536,
    )

    /**
     * Builds the 24 dragon orbit nodes around [origin] (offset to the End arena center) at minimum altitude [baseY].
     */
    @JvmStatic
    @JvmOverloads
    public fun nodes(origin: BlockPos = BlockPos.ZERO, baseY: Int = DEFAULT_ORBIT_Y): List<OrbitNode> {
        val list = ArrayList<OrbitNode>(24)
        for (i in 0 until 24) {
            val (x, z, yOffset, ring) = when {
                i < OUTER_RING_COUNT -> {
                    val a = 2.0 * (-PI + (PI / OUTER_RING_COUNT) * i)
                    OrbitSpec(Mth.floor(OUTER_RADIUS * cos(a)), Mth.floor(OUTER_RADIUS * sin(a)), 5, 0)
                }
                i < OUTER_RING_COUNT + MIDDLE_RING_COUNT -> {
                    val j = i - OUTER_RING_COUNT
                    val a = 2.0 * (-PI + (PI / MIDDLE_RING_COUNT) * j)
                    OrbitSpec(Mth.floor(MIDDLE_RADIUS * cos(a)), Mth.floor(MIDDLE_RADIUS * sin(a)), 15, 1)
                }
                else -> {
                    val j = i - OUTER_RING_COUNT - MIDDLE_RING_COUNT
                    val a = 2.0 * (-PI + (PI / INNER_RING_COUNT) * j)
                    OrbitSpec(Mth.floor(INNER_RADIUS * cos(a)), Mth.floor(INNER_RADIUS * sin(a)), 5, 2)
                }
            }
            list += OrbitNode(i, BlockPos(origin.x + x, maxOf(baseY, origin.y + yOffset), origin.z + z), ring)
        }
        return list
    }

    /**
     * Returns adjacent node indices of [nodeIndex] in Minecraft 26.3's 24-node dragon flight graph.
     */
    @JvmStatic
    public fun neighborsOf(nodeIndex: Int): List<Int> {
        if (nodeIndex !in 0 until 24) return emptyList()
        val mask = NODE_ADJACENCY[nodeIndex]
        return (0 until 24).filter { bit -> (mask and (1 shl bit)) != 0 }
    }

    /**
     * Finds the closest node index (`0..23`) in the 24-node graph to world position [pos].
     */
    @JvmStatic
    @JvmOverloads
    public fun closestNode(pos: Vec3, origin: BlockPos = BlockPos.ZERO, baseY: Int = DEFAULT_ORBIT_Y): Int {
        val graph = nodes(origin, baseY)
        return graph.minByOrNull { node ->
            val dx = node.pos.x - pos.x
            val dy = node.pos.y - pos.y
            val dz = node.pos.z - pos.z
            dx * dx + dy * dy + dz * dz
        }?.index ?: 0
    }

    /**
     * Whether [dragon] is currently orbiting clockwise around [origin] in Minecraft's XZ plane (`+X` east, `+Z` south),
     * inferred from the 2D cross product `(pos - origin) x deltaMovement`.
     */
    @JvmStatic
    @JvmOverloads
    public fun isClockwise(dragon: EnderDragon, origin: BlockPos = BlockPos.ZERO): Boolean {
        val rx = dragon.x - origin.x
        val rz = dragon.z - origin.z
        val vel = dragon.deltaMovement
        val cross = rx * vel.z - rz * vel.x
        if (abs(cross) > 1.0E-4) return cross > 0.0
        val yawRad = Math.toRadians(dragon.yRot.toDouble())
        val vx = -sin(yawRad)
        val vz = cos(yawRad)
        return rx * vz - rz * vx >= 0.0
    }

    /**
     * Predicts the next [steps] holding-pattern [OrbitNode]s along [dragon]'s current ring and clockwise/counter-
     * clockwise direction, matching `DragonHoldingPatternPhase.findNewTarget()`.
     */
    @JvmStatic
    @JvmOverloads
    public fun predictNextNodes(
        dragon: EnderDragon,
        steps: Int = 4,
        origin: BlockPos = BlockPos.ZERO,
        baseY: Int = DEFAULT_ORBIT_Y,
    ): List<OrbitNode> {
        val graph = nodes(origin, baseY)
        val cw = isClockwise(dragon, origin)
        var current = closestNode(dragon.position(), origin, baseY)
        val predicted = ArrayList<OrbitNode>(steps)
        repeat(steps.coerceAtLeast(0)) {
            current = stepRingNode(current, cw)
            predicted += graph[current]
        }
        return predicted
    }

    /**
     * Estimates ticks until [dragon] reaches [pillarTop] along its current orbit direction around [origin].
     */
    @JvmStatic
    @JvmOverloads
    public fun predictPillarEtaTicks(
        dragon: EnderDragon,
        pillarTop: BlockPos,
        origin: BlockPos = BlockPos.ZERO,
    ): Int {
        val directDist = dragon.headPosition.distanceTo(Vec3.atCenterOf(pillarTop))
        val speed = hypot(dragon.deltaMovement.x, dragon.deltaMovement.z).coerceIn(0.35, 1.35)
            .let { if (it < 0.05) DRAGON_CRUISE_SPEED else it }
        if (directDist <= 14.0) return (directDist / speed).roundToInt().coerceAtLeast(1)
        val cw = isClockwise(dragon, origin)
        val dAngle = atan2(dragon.z - origin.z, dragon.x - origin.x)
        val pAngle = atan2(pillarTop.z + 0.5 - origin.z, pillarTop.x + 0.5 - origin.x)
        var delta = if (cw) pAngle - dAngle else dAngle - pAngle
        while (delta < 0.0) delta += 2.0 * PI
        while (delta >= 2.0 * PI) delta -= 2.0 * PI
        val radius = hypot(pillarTop.x + 0.5 - origin.x, pillarTop.z + 0.5 - origin.z).coerceAtLeast(20.0)
        val arcDist = delta * radius + abs(hypot(dragon.x - origin.x, dragon.z - origin.z) - radius) * 0.5
        return (arcDist / speed).roundToInt().coerceAtLeast(1)
    }

    /**
     * Scans reachable obsidian pillars within [radius] of [searchCenter] and ranks them for autonomous zero-cycle
     * setup, choosing the best front/back pillar ahead of [dragon]'s orbit (preferring uncaged pillars with enough
     * arrival lead time to climb and place the blast shield).
     */
    @JvmStatic
    @JvmOverloads
    public fun rankZeroCyclePillars(
        level: BlockGetter,
        dragon: EnderDragon,
        searchCenter: BlockPos,
        radius: Int = 64,
    ): List<PillarCandidate> {
        val origin = dragon.fightOrigin?.takeIf { it != BlockPos.ZERO } ?: BlockPos.ZERO
        val sites = ZeroCycle.findAllPillarTopSites(level, searchCenter, radius)
        return sites.map { site ->
            val caged = hasIronBarCage(level, site.pillarTop)
            val nodeIdx = closestNode(Vec3.atCenterOf(site.pillarTop), origin, site.pillarTop.y)
            val eta = predictPillarEtaTicks(dragon, site.pillarTop, origin)
            val climbDist = hypot(
                (site.standPos.x - searchCenter.x).toDouble(),
                (site.standPos.z - searchCenter.z).toDouble(),
            ) + (site.standPos.y - searchCenter.y).coerceAtLeast(0) * 2.5
            val climbTicks = climbDist * 3.0
            val timingPenalty = if (eta < climbTicks * 0.5 && climbDist > 6.0) 60.0 else abs(eta - climbTicks) * 0.35
            val cagePenalty = if (caged) 120.0 else 0.0
            val heightPenalty = (site.pillarTop.y - searchCenter.y).coerceAtLeast(0) * 0.8
            val score = climbDist * 1.4 + timingPenalty + cagePenalty + heightPenalty
            PillarCandidate(site, site.pillarTop.y, caged, nodeIdx, eta, score)
        }.sortedBy { it.score }
    }

    /**
     * Whether any active [AreaEffectCloud] (dragon breath pool) in [level] overlaps [pos] within horizontal [margin].
     */
    @JvmStatic
    @JvmOverloads
    public fun isBreathHazard(level: Level, pos: Vec3, margin: Double = 0.35): Boolean {
        val box = AABB(
            pos.x - 8.0, pos.y - 3.0, pos.z - 8.0,
            pos.x + 8.0, pos.y + 3.0, pos.z + 8.0,
        )
        val clouds = level.getEntitiesOfClass(AreaEffectCloud::class.java, box) { it.isAlive && !it.isRemoved }
        return clouds.any { cloud ->
            val hDist = hypot(pos.x - cloud.x, pos.z - cloud.z)
            hDist <= cloud.radius.toDouble() + margin && abs(pos.y - cloud.y) <= 2.5
        }
    }

    /**
     * Picks an adjacent breath-free standing cell around [site] so zero-cycle can sidestep an [AreaEffectCloud]
     * without abandoning the bed at [PillarZeroCycleSite.bedFootPos]; null when no safe neighbor is reachable.
     */
    @JvmStatic
    public fun safeDodgeStand(level: Level, site: PillarZeroCycleSite): BlockPos? {
        val nearby = (-2..2).flatMap { dx -> (-2..2).map { dz -> site.standPos.offset(dx, 0, dz) } }
        val aroundPillar = Direction.Plane.HORIZONTAL.map { site.pillarTop.relative(it, 2) }
        val elevated = listOf(site.standPos.above(), site.shieldPos.above())
        val candidates = (nearby + elevated + aroundPillar).distinct().filter { cell ->
            cell != site.standPos &&
                cell != site.bedFootPos &&
                cell != site.bedFootPos.relative(site.bedFacing) &&
                level.getBlockState(cell.below()).isFaceSturdy(level, cell.below(), Direction.UP) &&
                level.getBlockState(cell).getCollisionShape(level, cell).isEmpty &&
                level.getBlockState(cell.above()).getCollisionShape(level, cell.above()).isEmpty &&
                Vec3.atCenterOf(cell).distanceTo(Vec3.atCenterOf(site.bedFootPos)) <= 4.5 &&
                !isBreathHazard(level, Vec3.atBottomCenterOf(cell))
        }
        return candidates.minByOrNull { it.distSqr(site.standPos) }
    }

    private fun stepRingNode(node: Int, clockwise: Boolean): Int = when {
        node < OUTER_RING_COUNT -> {
            val step = if (clockwise) 1 else OUTER_RING_COUNT - 1
            (node + step) % OUTER_RING_COUNT
        }
        node < OUTER_RING_COUNT + MIDDLE_RING_COUNT -> {
            val local = node - OUTER_RING_COUNT
            val step = if (clockwise) 1 else MIDDLE_RING_COUNT - 1
            OUTER_RING_COUNT + (local + step) % MIDDLE_RING_COUNT
        }
        else -> {
            val local = node - OUTER_RING_COUNT - MIDDLE_RING_COUNT
            val step = if (clockwise) 1 else INNER_RING_COUNT - 1
            OUTER_RING_COUNT + MIDDLE_RING_COUNT + (local + step) % INNER_RING_COUNT
        }
    }

    private fun hasIronBarCage(level: BlockGetter, pillarTop: BlockPos): Boolean {
        for (dx in -2..2) {
            for (dz in -2..2) {
                for (dy in 1..3) {
                    if (level.getBlockState(pillarTop.offset(dx, dy, dz)).`is`(Blocks.IRON_BARS)) return true
                }
            }
        }
        return false
    }

    private data class OrbitSpec(val x: Int, val z: Int, val yOffset: Int, val ring: Int)
}
