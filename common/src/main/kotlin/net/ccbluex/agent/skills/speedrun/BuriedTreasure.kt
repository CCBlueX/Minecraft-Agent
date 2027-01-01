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

package net.ccbluex.agent.skills.speedrun

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid

private const val TREASURE_LOCAL_COORD = 9
private const val VERTICAL_SCAN_RANGE = 16

/**
 * Candidate Java Edition buried-treasure excavation column at chunk-local `(9, 9)` ([columnX], [columnZ]) with top
 * solid surface [surfaceY] and whether its overburden is beach/ocean sand or gravel ([isBeachOverburden]).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BuriedTreasureSite(
    public val chunkX: Int,
    public val chunkZ: Int,
    public val columnX: Int,
    public val columnZ: Int,
    public val surfaceY: Int,
    public val isBeachOverburden: Boolean,
) {
    public val surfacePos: BlockPos get() = BlockPos(columnX, surfaceY, columnZ)
}

/**
 * Pure chunk-`(9, 9)` coordinate geometry and overburden checks for Java Edition buried-treasure excavation.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object BuriedTreasure {

    private val BEACH_BLOCKS = setOf(Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL, Blocks.SANDSTONE)

    /**
     * Exact world `(x, z)` column where Java Edition places buried treasure inside chunk ([chunkX], [chunkZ]).
     */
    @JvmStatic
    public fun treasureColumn(chunkX: Int, chunkZ: Int): Pair<Int, Int> =
        ((chunkX shl 4) + TREASURE_LOCAL_COORD) to ((chunkZ shl 4) + TREASURE_LOCAL_COORD)

    /**
     * Whether [pos] lies on a chunk-local `(9, 9)` buried-treasure column.
     */
    @JvmStatic
    public fun isTreasureColumn(pos: BlockPos): Boolean =
        (pos.x and 15) == TREASURE_LOCAL_COORD && (pos.z and 15) == TREASURE_LOCAL_COORD

    /**
     * Finds the surface block of the chunk-`(9, 9)` column inside ([chunkX], [chunkZ]) near [referenceY]; null when
     * no diggable solid surface is loaded there.
     */
    @JvmStatic
    @JvmOverloads
    public fun findCandidateSite(
        level: BlockGetter,
        chunkX: Int,
        chunkZ: Int,
        referenceY: Int = 64,
    ): BuriedTreasureSite? {
        val (x, z) = treasureColumn(chunkX, chunkZ)
        val surfaceY = findSurfaceY(level, x, z, referenceY) ?: return null
        val state = level.getBlockState(BlockPos(x, surfaceY, z))
        val isBeach = state.block in BEACH_BLOCKS
        return BuriedTreasureSite(chunkX, chunkZ, x, z, surfaceY, isBeach)
    }

    /**
     * Candidate chunk-`(9, 9)` columns within [chunkRadius] chunks of [origin], prioritizing beach/ocean overburden
     * and nearest distance.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbySites(
        level: BlockGetter,
        origin: BlockPos,
        chunkRadius: Int = 1,
    ): List<BuriedTreasureSite> {
        val baseCx = origin.x shr 4
        val baseCz = origin.z shr 4
        val sites = ArrayList<BuriedTreasureSite>()
        for (cx in (baseCx - chunkRadius)..(baseCx + chunkRadius)) {
            for (cz in (baseCz - chunkRadius)..(baseCz + chunkRadius)) {
                findCandidateSite(level, cx, cz, origin.y)?.let(sites::add)
            }
        }
        return sites.sortedWith(
            compareByDescending<BuriedTreasureSite> { it.isBeachOverburden }
                .thenBy { it.surfacePos.distSqr(origin) },
        )
    }

    internal fun findSurfaceY(level: BlockGetter, x: Int, z: Int, referenceY: Int): Int? {
        for (y in (referenceY + VERTICAL_SCAN_RANGE) downTo (referenceY - VERTICAL_SCAN_RANGE)) {
            val pos = BlockPos(x, y, z)
            val state = level.getBlockState(pos)
            if (state.isAir || !state.fluidState.isEmpty) continue
            if (isChestAt(level, pos, state)) return y
            if (state.getDestroySpeed(level, pos) >= 0f) return y
        }
        return null
    }

    internal fun isChestAt(level: BlockGetter, pos: BlockPos, state: BlockState = level.getBlockState(pos)): Boolean =
        state.`is`(BlockKind.CHEST) || level.getBlockEntity(pos) == BlockEntityType.CHEST
}

/**
 * Excavates the Java Edition chunk-`(9, 9)` buried-treasure column inside chunk ([chunkX], [chunkZ]): walks to the
 * column edge, digs down through sand/gravel/dirt up to [maxDepth] blocks while aborting on lava, and immediately
 * loots the treasure chest for iron, TNT, diamonds, gold, and food. Returns the number of stacks looted.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.excavateBuriedTreasure(
    chunkX: Int,
    chunkZ: Int,
    maxDepth: Int = 10,
): Int {
    val site = BuriedTreasure.findCandidateSite(body.level, chunkX, chunkZ, body.player.blockY) ?: return 0
    val stand = findTreasureStand(site.surfacePos)
    if (stand != null) {
        if (goTo(Vec3.atBottomCenterOf(stand), 0.55) != Ending.ARRIVED) return 0
    } else if (goTo(Vec3.atBottomCenterOf(site.surfacePos.above()), 1.8) != Ending.ARRIVED) {
        return 0
    }
    val chest = digColumnForChest(site.surfacePos, maxDepth) ?: return 0
    return lootSpeedrunChest(chest)
}

/**
 * Probes nearby chunk-`(9, 9)` columns within [chunkRadius] chunks for a buried treasure chest and loots it; returns
 * the number of speedrun stacks taken.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.excavateNearestBuriedTreasure(chunkRadius: Int = 1, maxDepth: Int = 10): Int {
    val sites = BuriedTreasure.findNearbySites(body.level, body.player.blockPosition(), chunkRadius)
    for (site in sites) {
        if (!body.player.isAlive) break
        val taken = excavateBuriedTreasure(site.chunkX, site.chunkZ, maxDepth)
        if (taken > 0) return taken
    }
    return 0
}

private suspend fun Agent.digColumnForChest(top: BlockPos, maxDepth: Int): BlockPos? {
    var current = top
    var found: BlockPos? = null
    for (step in 0 until maxDepth) {
        found = findExposedChestNear(current)
        if (found != null || !body.player.isAlive || !digTreasureLayer(current)) break
        current = current.below()
        found = findExposedChestNear(current)
        if (found != null) break
    }
    return found
}

private suspend fun Agent.digTreasureLayer(pos: BlockPos): Boolean {
    if (hasLavaAdjacent(pos)) return false
    val state = body.level.getBlockState(pos)
    if (state.isAir || !state.fluidState.isEmpty) return true
    val speed = state.getDestroySpeed(body.level, pos)
    return speed >= 0f && speed < 20f && dig(pos, forDrops = false)
}

private fun Agent.findExposedChestNear(pos: BlockPos): BlockPos? {
    val level = body.level
    if (BuriedTreasure.isChestAt(level, pos)) return pos
    return Direction.Plane.HORIZONTAL.map { pos.relative(it) }
        .firstOrNull { BuriedTreasure.isChestAt(level, it) }
}

private fun Agent.hasLavaAdjacent(pos: BlockPos): Boolean {
    val level = body.level
    val check = listOf(pos, pos.below()) + Direction.Plane.HORIZONTAL.map { pos.relative(it) }
    return check.any { level.getFluidState(it).type == Fluid.LAVA }
}

private fun Agent.findTreasureStand(surface: BlockPos): BlockPos? {
    val level = body.level
    val playerPos = body.player.blockPosition()
    return Direction.Plane.HORIZONTAL.asSequence()
        .map { surface.relative(it).above() }
        .filter { stand ->
            level.getBlockState(stand.below()).isFaceSturdy(level, stand.below(), Direction.UP) &&
                level.getFluidState(stand.below()).isEmpty &&
                level.getBlockState(stand).getCollisionShape(level, stand).isEmpty &&
                level.getBlockState(stand.above()).getCollisionShape(level, stand.above()).isEmpty
        }
        .minByOrNull { it.distSqr(playerPos) }
}
