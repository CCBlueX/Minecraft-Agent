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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.portal.PortalFrames
import net.ccbluex.agent.skills.portal.PortalResult
import net.ccbluex.agent.skills.portal.PortalSite
import net.ccbluex.agent.skills.portal.buildAndLightPortal
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
import kotlin.math.abs
import kotlin.math.hypot

private const val STRUCTURE_MIN_SIGNATURE = 3
private const val DEFAULT_BLIND_RING_RADIUS = 200
private const val WAYPOINT_TICK_LIMIT = 400

/**
 * Major Nether structures targeted during an Any% speedrun.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class NetherStructure {
    FORTRESS,
    BASTION,
}

/**
 * Block-signature detectors, region-quadrant scan waypoints, and Nether `/8` blind-travel coordinate calculators.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object NetherStructures {

    /**
     * Detects a Nether Fortress near [center] by its signature `nether_bricks` / `nether_brick_fence` blocks; returns
     * the nearest signature block when at least three matching blocks are present.
     */
    @JvmStatic
    @JvmOverloads
    public fun detectFortress(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 48,
        depth: Int = 24,
    ): BlockPos? {
        val hits = level.nearestBlocks(center, radius, depth, STRUCTURE_MIN_SIGNATURE) { _, state ->
            state.`is`(Blocks.NETHER_BRICKS) || state.`is`(Blocks.NETHER_BRICK_FENCE)
        }
        return hits.firstOrNull().takeIf { hits.size >= STRUCTURE_MIN_SIGNATURE }
    }

    /**
     * Detects a Bastion Remnant near [center] by its signature `polished_blackstone_bricks`, `gilded_blackstone`, or
     * `gold_block` blocks; returns the nearest signature block when at least three matching blocks are present.
     */
    @JvmStatic
    @JvmOverloads
    public fun detectBastion(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 48,
        depth: Int = 24,
    ): BlockPos? {
        val hits = level.nearestBlocks(center, radius, depth, STRUCTURE_MIN_SIGNATURE) { _, state ->
            state.`is`(Blocks.POLISHED_BLACKSTONE_BRICKS) ||
                state.`is`(Blocks.GILDED_BLACKSTONE) ||
                state.`is`(Blocks.GOLD_BLOCK)
        }
        return hits.firstOrNull().takeIf { hits.size >= STRUCTURE_MIN_SIGNATURE }
    }

    /**
     * Detects [structure] within [radius] horizontally and [depth] vertically of [center].
     */
    @JvmStatic
    @JvmOverloads
    public fun detect(
        level: BlockGetter,
        center: BlockPos,
        structure: NetherStructure,
        radius: Int = 48,
        depth: Int = 24,
    ): BlockPos? = when (structure) {
        NetherStructure.FORTRESS -> detectFortress(level, center, radius, depth)
        NetherStructure.BASTION -> detectBastion(level, center, radius, depth)
    }

    /**
     * Directional quadrant waypoints spaced [stepDistance] blocks from [origin] across the four Nether structure
     * quadrants (`+,+`, `-,+`, `-,-`, `+,-`).
     */
    @JvmStatic
    @JvmOverloads
    public fun quadrantWaypoints(origin: BlockPos, stepDistance: Int = 96): List<BlockPos> = listOf(
        origin.offset(stepDistance, 0, stepDistance),
        origin.offset(-stepDistance, 0, stepDistance),
        origin.offset(-stepDistance, 0, -stepDistance),
        origin.offset(stepDistance, 0, -stepDistance),
        origin.offset(stepDistance * 2, 0, 0),
        origin.offset(0, 0, stepDistance * 2),
        origin.offset(-stepDistance * 2, 0, 0),
        origin.offset(0, 0, -stepDistance * 2),
    )

    /**
     * Optimal Nether `/8` blind-travel coordinates on the first stronghold ring (Nether radius ~180..220 -> Overworld
     * ~1440..1760), projecting along the ray from world origin through ([originX], [originZ]).
     */
    @JvmStatic
    @JvmOverloads
    public fun optimalBlindTravelCoords(
        originX: Int,
        originZ: Int,
        ringRadius: Int = DEFAULT_BLIND_RING_RADIUS,
    ): Pair<Int, Int> {
        val dist = hypot(originX.toDouble(), originZ.toDouble())
        if (dist < 1.0) return ringRadius to 0
        val scale = ringRadius.toDouble() / dist
        return Mth.floor(originX * scale) to Mth.floor(originZ * scale)
    }

    /**
     * Target Nether coordinates for `/8` travel: uses [estimate]'s triangulated `(netherX, netherZ)` when available,
     * else [optimalBlindTravelCoords] on the first stronghold ring.
     */
    @JvmStatic
    @JvmOverloads
    public fun blindTravelTarget(
        estimate: StrongholdEstimate?,
        originX: Int,
        originZ: Int,
        ringRadius: Int = DEFAULT_BLIND_RING_RADIUS,
    ): Pair<Int, Int> = estimate?.let { it.netherX to it.netherZ }
        ?: optimalBlindTravelCoords(originX, originZ, ringRadius)
}

/**
 * Searches the Nether for [structure] by scanning immediately around the player and then traversing quadrant
 * waypoints (skipping mutually exclusive 27-chunk `NETHER_COMPLEXES` quadrants in [excludedRegions] or whenever the
 * opposite structure is detected nearby) while drinking Fire Resistance near fire/lava, covering magma/lava hazards
 * safely, and deflecting or sidestepping incoming ghast fireballs. Returns the first discovered structure position,
 * or null.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.searchNetherStructure(
    structure: NetherStructure,
    maxWaypoints: Int = 4,
    stepDistance: Int = 64,
    scanRadius: Int = 48,
    excludedRegions: Set<NetherRegion> = emptySet(),
): BlockPos? {
    val startPos = body.player.blockPosition()
    NetherStructures.detect(body.level, startPos, structure, scanRadius)?.let { return it }
    if (isNearFireHazard() && !body.player.hasEffect(MobEffects.FIRE_RESISTANCE)) {
        drinkFireResistance()
    }
    val excluded = buildSet {
        addAll(excludedRegions)
        NetherRegions.detectExcludedRegion(body.level, startPos, structure, scanRadius)?.let(::add)
    }
    val waypoints = if (excluded.isNotEmpty()) {
        NetherRegions.adjacentSearchWaypoints(startPos, excluded, maxWaypoints, stepDistance)
    } else {
        NetherStructures.quadrantWaypoints(startPos, stepDistance).take(maxWaypoints)
    }
    for (waypoint in waypoints) {
        if (!body.player.isAlive) return null
        val found = walkNetherSafely(Vec3.atBottomCenterOf(waypoint), arrivalRadius = 4.0) {
            NetherStructures.detect(body.level, body.player.blockPosition(), structure, scanRadius)
        }
        if (found != null) return found
    }
    return NetherStructures.detect(body.level, body.player.blockPosition(), structure, scanRadius)
}

/**
 * Executes Nether `/8` blind travel to ([targetNetherX], [targetNetherZ]) while handling ghast fireballs and fire
 * resistance, then optionally builds and lights a return Nether portal at the destination using carried obsidian.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.netherBlindTravel(
    targetNetherX: Int,
    targetNetherZ: Int,
    buildExitPortal: Boolean = true,
    arrivalRadius: Double = 4.0,
): PortalResult {
    if (isNearFireHazard() && !body.player.hasEffect(MobEffects.FIRE_RESISTANCE)) {
        drinkFireResistance()
    }
    val destination = Vec3(targetNetherX + 0.5, body.player.y, targetNetherZ + 0.5)
    walkNetherSafely<Unit>(destination, arrivalRadius) { null }
    val reached = hypot(body.player.x - destination.x, body.player.z - destination.z) <= arrivalRadius + 4.0
    if (!reached) return PortalResult.Failed("could not reach blind travel target ($targetNetherX, $targetNetherZ)")
    if (!buildExitPortal) {
        val site = findObsidianPortalSite(body.level, body.player.blockPosition())
            ?: PortalSite(body.player.blockPosition().offset(-1, -1, -2), Direction.EAST, Direction.SOUTH)
        return PortalResult.Built(site)
    }
    val existing = PortalFrames.findExisting(body.level, body.player.blockPosition(), radius = 16)
    val site = existing ?: findObsidianPortalSite(body.level, body.player.blockPosition())
        ?: return PortalResult.Failed("no clear 4x5 space for exit portal at ($targetNetherX, $targetNetherZ)")
    return buildAndLightPortal(site, lavaRadius = 8)
}

/**
 * Executes Nether `/8` blind travel targeting [estimate]'s Nether coordinates or the optimal stronghold ring.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.netherBlindTravel(
    estimate: StrongholdEstimate?,
    buildExitPortal: Boolean = true,
): PortalResult {
    val feet = body.player.blockPosition()
    val (tx, tz) = NetherStructures.blindTravelTarget(estimate, feet.x, feet.z)
    return netherBlindTravel(tx, tz, buildExitPortal)
}

/**
 * Safely bridges a short lava or magma hazard toward [target] using carried building blocks with safeWalk enabled.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.bridgeNetherGap(target: Vec3, maxBlocks: Int = 8): Boolean {
    if (isNearFireHazard() && !body.player.hasEffect(MobEffects.FIRE_RESISTANCE)) {
        drinkFireResistance()
    }
    val dir = cardinalDirectionTowards(target.subtract(body.player.position()))
    body.safeWalk = true
    var placed = 0
    try {
        repeat(maxBlocks) {
            if (!body.player.isAlive) return placed > 0
            val aheadFloor = body.player.blockPosition().relative(dir).below()
            val stepped = coverGapAhead(aheadFloor) ?: return placed > 0
            if (stepped) placed++
            walkTo(Vec3.atBottomCenterOf(body.player.blockPosition().relative(dir)), 0.4)
        }
    } finally {
        body.safeWalk = false
    }
    return placed > 0
}

private fun cardinalDirectionTowards(delta: Vec3): Direction = if (abs(delta.x) >= abs(delta.z)) {
    if (delta.x >= 0.0) Direction.EAST else Direction.WEST
} else {
    if (delta.z >= 0.0) Direction.SOUTH else Direction.NORTH
}

private suspend fun Agent.coverGapAhead(aheadFloor: BlockPos): Boolean? {
    val floorState = body.level.getBlockState(aheadFloor)
    val hazard = floorState.canBeReplaced() || floorState.`is`(Blocks.LAVA) || floorState.`is`(Blocks.MAGMA_BLOCK)
    if (!hazard) return false
    val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
        isBuildingBlock(body.player.inventory.getItem(it))
    } ?: return null
    val targetCell = if (floorState.`is`(Blocks.MAGMA_BLOCK)) aheadFloor.above() else aheadFloor
    return placeBlock(slot, targetCell)
}

private suspend fun <T> Agent.walkNetherSafely(
    target: Vec3,
    arrivalRadius: Double,
    detect: () -> T?,
): T? {
    var found: T? = null
    var ending: Ending? = null
    navigator.moveTo(target, arrivalRadius) { ending = it }
    try {
        tickUntil { elapsed ->
            if (!body.player.isAlive || elapsed >= WAYPOINT_TICK_LIMIT) return@tickUntil true
            found = detect()
            if (found != null) return@tickUntil true
            if (tickNetherDefense()) {
                navigator.stop()
                return@tickUntil false
            }
            if (ending != null) {
                val dist = hypot(body.player.x - target.x, body.player.z - target.z)
                if (dist <= arrivalRadius + 1.0) return@tickUntil true
                ending = null
                navigator.moveTo(target, arrivalRadius) { ending = it }
            }
            false
        }
    } finally {
        navigator.stop()
    }
    return found
}

private fun findObsidianPortalSite(level: BlockGetter, center: BlockPos): PortalSite? {
    val orientations = listOf(
        Direction.EAST to Direction.SOUTH,
        Direction.EAST to Direction.NORTH,
        Direction.SOUTH to Direction.EAST,
        Direction.SOUTH to Direction.WEST,
    )
    var best: PortalSite? = null
    var bestDist = Double.MAX_VALUE
    for (dx in -4..4) {
        for (dz in -4..4) {
            val origin = BlockPos(center.x + dx, center.y, center.z + dz)
            for ((right, front) in orientations) {
                val site = PortalSite(origin, right, front)
                val collidesPlayer = (0..3).any { col -> site.at(col, 0, 0) == center }
                if (collidesPlayer || !isClearSurfaceObsidianSite(level, site)) continue
                val stand = BlockPos(site.standPos.x, center.y, site.standPos.z)
                val dist = stand.distSqr(center)
                if (dist < bestDist) {
                    bestDist = dist
                    best = site
                }
            }
        }
    }
    return best
}

private fun isClearSurfaceObsidianSite(level: BlockGetter, site: PortalSite): Boolean {
    val baseReady = (0..3).all { col ->
        val floorCell = site.at(col, -1, 0)
        val shoreCell = site.at(col, -1, 1)
        level.getBlockState(floorCell).isFaceSturdy(level, floorCell, Direction.UP) &&
            level.getBlockState(shoreCell).isFaceSturdy(level, shoreCell, Direction.UP)
    }
    if (!baseReady) return false
    val aboveCells = site.bottom + site.leftPillar + site.rightPillar + site.topBar + site.interior + listOf(
        site.at(0, 0, 0), site.at(3, 0, 0), site.at(0, 4, 0), site.at(3, 4, 0),
        site.at(0, 0, 1), site.at(0, 1, 1), site.at(0, 2, 1),
        site.at(1, 0, 1), site.at(1, 1, 1), site.at(1, 2, 1),
        site.at(2, 0, 1), site.at(2, 1, 1), site.at(2, 2, 1), site.at(2, 3, 1),
        site.at(3, 0, 1), site.at(3, 1, 1), site.at(3, 2, 1), site.at(3, 3, 1), site.at(3, 4, 1),
    )
    return aboveCells.all { pos ->
        val state = level.getBlockState(pos)
        (state.isAir || state.canBeReplaced() || state.`is`(Blocks.OBSIDIAN)) && state.fluidState.isEmpty
    }
}
