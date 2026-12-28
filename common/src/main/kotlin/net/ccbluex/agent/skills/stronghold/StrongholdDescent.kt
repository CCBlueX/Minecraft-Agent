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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Silverfish

private const val MAX_SAFE_DROP = 3
private const val MIN_STRONGHOLD_SIGNATURE = 2

/**
 * Stronghold block signature detection and column-safety checks for safe 2x1 dig-down descent.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object StrongholdBlocks {

    private val SIGNATURE: Set<Block> = setOf(
        Blocks.STONE_BRICKS,
        Blocks.MOSSY_STONE_BRICKS,
        Blocks.CRACKED_STONE_BRICKS,
        Blocks.IRON_BARS,
        Blocks.IRON_DOOR,
        Blocks.END_PORTAL_FRAME,
        Blocks.END_PORTAL,
    )

    /**
     * Whether [state] is a stronghold architectural block.
     */
    @JvmStatic
    public fun isStrongholdBlock(state: BlockState): Boolean = state.block in SIGNATURE

    /**
     * Detects stronghold blocks within [radius] horizontally and [depth] vertically of [center]; returns the nearest
     * stronghold block when at least two signature blocks (or any end portal frame) are present.
     */
    @JvmStatic
    @JvmOverloads
    public fun detectStronghold(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 5,
        depth: Int = 4,
    ): BlockPos? {
        val hits = level.nearestBlocks(center, radius, depth, 8) { _, state -> isStrongholdBlock(state) }
        val frame = hits.firstOrNull { level.getBlockState(it).`is`(Blocks.END_PORTAL_FRAME) }
        if (frame != null) return frame
        return hits.firstOrNull().takeIf { hits.size >= MIN_STRONGHOLD_SIGNATURE }
    }

    /**
     * Whether stepping into [feetPos] during a 2x1 dig-down is safe: no fluids in or adjacent to the shaft cells
     * (`feetPos`, `feetPos.above()`, `feetPos.below()`), and solid dry floor within [maxDrop] blocks below [feetPos].
     */
    @JvmStatic
    @JvmOverloads
    public fun isColumnStepSafe(level: BlockGetter, feetPos: BlockPos, maxDrop: Int = MAX_SAFE_DROP): Boolean {
        val shaft = listOf(feetPos.above(), feetPos, feetPos.below())
        if (shaft.any { hasFluidAround(level, it) }) return false
        for (drop in 1..maxDrop) {
            val probe = feetPos.below(drop)
            val state = level.getBlockState(probe)
            if (!state.fluidState.isEmpty) return false
            if (state.isFaceSturdy(level, probe, Direction.UP)) return true
        }
        return false
    }

    private fun hasFluidAround(level: BlockGetter, cell: BlockPos): Boolean =
        !level.getFluidState(cell).isEmpty || Direction.entries.any { !level.getFluidState(cell.relative(it)).isEmpty }
}

/**
 * Safely digs a 2x1 alternating vertical shaft straight down toward [targetY], standing on one column while digging
 * and inspecting the adjacent column so the player never falls blindly into lava, caves, or the void. Stops early and
 * returns the stronghold block when [stopOnStronghold] detects stronghold stone bricks or portal frames; returns the
 * reached feet position on arriving at [targetY], or null when blocked by hazards.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.digDownTwoByOne(
    targetY: Int = -32,
    stopOnStronghold: Boolean = true,
    maxSteps: Int = 128,
): BlockPos? {
    var safeCol = body.player.blockPosition()
    var digCol = pickAdjacentDigColumn(safeCol) ?: return null
    for (step in 0 until maxSteps) {
        if (!body.player.isAlive) return null
        val feet = body.player.blockPosition()
        val found = if (stopOnStronghold) enteredStrongholdAt(body.level, feet) else null
        if (found != null) return found
        if (feet.y <= targetY || feet.y <= body.level.minY + 5) break
        val digTarget = nextSafeDigTarget(safeCol, digCol)
        if (digTarget == null || !stepSafeTwoByOne(safeCol, digTarget)) return null
        val landed = body.player.blockPosition()
        val oldSafe = safeCol
        safeCol = landed
        digCol = BlockPos(oldSafe.x, landed.y, oldSafe.z)
    }
    return body.player.blockPosition()
}

private fun enteredStrongholdAt(level: BlockGetter, feet: BlockPos): BlockPos? {
    val hit = StrongholdBlocks.detectStronghold(level, feet, radius = 3, depth = 1) ?: return null
    val openNeighbors = Direction.Plane.HORIZONTAL.count { dir ->
        val side = feet.relative(dir)
        level.getBlockState(side).getCollisionShape(level, side).isEmpty &&
            level.getBlockState(side.above()).getCollisionShape(level, side.above()).isEmpty
    }
    return hit.takeIf { openNeighbors >= 2 }
}

private fun Agent.nextSafeDigTarget(safeCol: BlockPos, preferredCol: BlockPos): BlockPos? {
    val nextY = safeCol.y - 1
    val primary = BlockPos(preferredCol.x, nextY, preferredCol.z)
    if (StrongholdBlocks.isColumnStepSafe(body.level, primary)) return primary
    val alt = pickAdjacentDigColumn(safeCol, exclude = preferredCol) ?: return null
    val fallback = BlockPos(alt.x, nextY, alt.z)
    return fallback.takeIf { StrongholdBlocks.isColumnStepSafe(body.level, it) }
}

/**
 * Explores stronghold corridors by 3D breadth-first search (preferring stone-brick hallways and clearing blocking
 * doors) until an [EndPortalRoom] is discovered within scan range; null when [maxVisited] rooms or [timeoutTicks]
 * elapse without finding frames.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.searchStrongholdForPortalRoom(
    maxVisited: Int = 24,
    stepSize: Int = 5,
    timeoutTicks: Int = 2400,
): EndPortalRoom? {
    findEndPortalRoom(radius = 24, depth = 10)?.let { return it }
    val startTick = ticks
    val start = quantize(body.player.blockPosition(), stepSize)
    val visited = HashSet<BlockPos>().apply { add(start) }
    val frontier = ArrayDeque<BlockPos>().apply { add(start) }
    var explored = 0
    while (frontier.isNotEmpty() && explored < maxVisited && body.player.isAlive &&
        ticks - startTick < timeoutTicks
    ) {
        val current = frontier.removeFirst()
        explored++
        if (current.distSqr(body.player.blockPosition()) > 9.0) {
            goTo(Vec3.atBottomCenterOf(current), 2.5)
        }
        findEndPortalRoom(radius = 20, depth = 10)?.let { return it }
        for (neighbor in corridorNeighbors(current, stepSize)) {
            if (visited.add(neighbor)) frontier.addLast(neighbor)
        }
    }
    return findEndPortalRoom(radius = 24, depth = 10)
}

/**
 * Neutralizes the silverfish spawner inside stronghold portal [room] so silverfish cannot knock the player into the
 * portal lava: clears immediate silverfish, breaks the [Blocks.SPAWNER] when carrying a pickaxe and [breakSpawner] is
 * true, or boxes it off with building blocks otherwise. Returns true when no active unblocked spawner remains.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.neutralizePortalRoomSpawner(
    room: EndPortalRoom,
    breakSpawner: Boolean = true,
): Boolean {
    clearNearbySilverfish()
    val spawner = body.level.nearestBlocks(room.center, 10, 4, 1) { _, state ->
        state.`is`(Blocks.SPAWNER)
    }.firstOrNull() ?: return true
    if (breakSpawner && pickaxeTier() >= 1 && dig(spawner, forDrops = false)) {
        clearNearbySilverfish()
        return true
    }
    val encased = encaseSpawner(spawner)
    clearNearbySilverfish()
    return encased
}

/**
 * Full stronghold portal room sequence: locates the portal room (via corridor BFS if not immediately visible),
 * neutralizes the silverfish spawner, fills missing end portal frames with eyes of ender, and enters The End.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.prepareAndEnterEndPortal(
    radius: Int = 32,
    timeoutTicks: Int = 120,
): Boolean {
    val room = findEndPortalRoom(radius) ?: searchStrongholdForPortalRoom() ?: return false
    neutralizePortalRoomSpawner(room)
    return enterEndPortal(radius, timeoutTicks)
}

private suspend fun Agent.stepSafeTwoByOne(safeCol: BlockPos, digTarget: BlockPos): Boolean {
    if (body.player.blockPosition() != safeCol) {
        goTo(Vec3.atBottomCenterOf(safeCol), 0.35)
    }
    val level = body.level
    val toDig = listOf(digTarget.above(2), digTarget.above(), digTarget)
    for (cell in toDig) {
        val state = level.getBlockState(cell)
        if (state.isAir || state.canBeReplaced()) continue
        if (!dig(cell, forDrops = false)) return false
    }
    if (!StrongholdBlocks.isColumnStepSafe(level, digTarget)) return false
    val landing = (1..MAX_SAFE_DROP)
        .map { digTarget.below(it) }
        .firstOrNull { level.getBlockState(it).isFaceSturdy(level, it, Direction.UP) }
        ?.above() ?: return false
    return goTo(Vec3.atBottomCenterOf(landing), 0.35) == Ending.ARRIVED ||
        body.player.blockPosition().y <= digTarget.y
}

private fun Agent.pickAdjacentDigColumn(safeCol: BlockPos, exclude: BlockPos? = null): BlockPos? {
    val level = body.level
    return Direction.Plane.HORIZONTAL.asSequence()
        .map { safeCol.relative(it) }
        .filter { it != exclude }
        .firstOrNull { col -> StrongholdBlocks.isColumnStepSafe(level, col.below()) }
}

private fun Agent.corridorNeighbors(center: BlockPos, stepSize: Int): List<BlockPos> {
    val level = body.level
    val candidates = ArrayList<Pair<BlockPos, Int>>()
    for (dir in Direction.Plane.HORIZONTAL) {
        for (dy in listOf(0, -stepSize, stepSize)) {
            val probe = center.relative(dir, stepSize).above(dy)
            val walkable = findWalkableInColumn(probe) ?: continue
            val strongholdScore = if (StrongholdBlocks.detectStronghold(level, walkable, 3, 2) != null) 0 else 1
            candidates += walkable to strongholdScore
        }
    }
    return candidates.sortedBy { it.second }.map { it.first }
}

private fun Agent.findWalkableInColumn(probe: BlockPos): BlockPos? {
    val level = body.level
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

private fun quantize(pos: BlockPos, step: Int): BlockPos =
    BlockPos((pos.x / step) * step, pos.y, (pos.z / step) * step)

private suspend fun Agent.encaseSpawner(spawner: BlockPos): Boolean {
    val cover = Direction.Plane.HORIZONTAL.map { spawner.relative(it) } + spawner.above()
    var blocked = 0
    for (cell in cover) {
        if (!body.level.getBlockState(cell).canBeReplaced()) {
            blocked++
            continue
        }
        val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { isBuildingBlock(body.player.inventory.getItem(it)) }
            ?: break
        if (placeBlock(slot, cell)) blocked++
    }
    return blocked >= 4
}

private suspend fun Agent.clearNearbySilverfish() {
    val player = body.player
    val fish = body.level.getEntitiesOfClass(Silverfish::class.java, player.boundingBox.inflate(6.0)) {
        it.isAlive && !it.isDeadOrDying
    }
    if (fish.isEmpty()) return
    val weapon = player.inventory.bestSlot(GearScore::weaponScore)
    try {
        val hotbar = if (weapon >= 0) hold(weapon) else -1
        for (target in fish) engageSilverfish(target, hotbar)
    } finally {
        body.releaseHotbarSlot()
    }
}

private suspend fun Agent.engageSilverfish(target: Silverfish, hotbar: Int) {
    val player = body.player
    tickConditional(30) {
        if (!target.isAlive || !player.isAlive) return@tickConditional true
        if (hotbar >= 0) body.selectHotbarSlot(hotbar)
        val aim = ViewRotation.fromVector(target.boundingBox.center.subtract(player.eyePosition))
        body.look(aim, LookPurpose.AIM)
        strikeOrCloseIn(target)
        false
    }
}

private fun Agent.strikeOrCloseIn(target: Silverfish) {
    if (body.player.distanceTo(target) <= body.maxAttackReach) {
        takeMovement()
        if (body.attackStrength >= 0.9f) body.attack(target)
    } else {
        walkTo(target.position(), 1.8)
    }
}
