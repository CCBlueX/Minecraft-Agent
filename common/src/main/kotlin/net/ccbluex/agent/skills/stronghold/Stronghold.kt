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
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EyeOfEnder
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs
import kotlin.math.roundToInt

private const val EYE_SPAWN_WAIT = 15
private const val EYE_SAMPLE_START_TICK = 4
private const val EYE_TRACK_LIMIT = 95
private const val THROW_PITCH = -20f

/**
 * Result of throwing and observing one eye of ender.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface EyeReading {

    /**
     * Observed [eyeThrow] bearing (null when the eye plunged straight down over the stronghold), whether it is
     * [isOverhead], and the last seen eye position [lastPosition] for drop recovery.
     */
    public data class Observed(
        public val eyeThrow: EyeThrow?,
        public val isOverhead: Boolean,
        public val lastPosition: Vec3,
    ) : EyeReading

    /**
     * Could not throw or observe an eye of ender.
     */
    public data class Failed(public val reason: String) : EyeReading
}

/**
 * A discovered stronghold end portal room: its 3 by 3 [center] and its surrounding [frames].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EndPortalRoom(
    public val center: BlockPos,
    public val frames: List<BlockPos>,
) {

    /**
     * Portal frame blocks in [level] that still need an eye of ender (`eye=false`).
     */
    public fun emptyFrames(level: BlockGetter): List<BlockPos> = frames.filter { pos ->
        val state = level.getBlockState(pos)
        state.`is`(Blocks.END_PORTAL_FRAME) && state.getOptionalValue(BlockStateProperties.EYE) != true
    }

    /**
     * Whether any cell in the 3 by 3 portal opening around [center] is an active end portal block.
     */
    public fun isLit(level: BlockGetter): Boolean = BlockPos.betweenClosed(
        center.offset(-1, 0, -1),
        center.offset(1, 0, 1),
    ).any { level.getBlockState(it).`is`(Blocks.END_PORTAL) }
}

/**
 * Throws an eye of ender, tracks the spawned [EyeOfEnder] entity trajectory for sub-degree bearing accuracy, and
 * recovers the dropped eye when it survives.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.throwAndTrackEye(recoverDrop: Boolean = true): EyeReading {
    val slot = eyeSlot() ?: return EyeReading.Failed("no ender eye carried")
    val existing = nearbyEyes().mapTo(HashSet()) { it.id }
    val eye = launchEye(slot, existing) ?: return EyeReading.Failed("no eye of ender spawned")
    val (start, end) = trackEyeFlight(eye)
    if (recoverDrop && body.player.isAlive && end.distanceTo(body.player.position()) <= 20.0) {
        pickUpItems(end)
    }
    val overhead = EyeThrow.isOverhead(start, end)
    val bearing = if (overhead) null else EyeThrow.fromPositions(start, end)
    return EyeReading.Observed(bearing, overhead, end)
}

/**
 * Locates the stronghold by throwing eyes of ender and triangulating their trajectories: takes a first throw, walks
 * [offsetDistance] blocks perpendicular for a wide parallax second throw, and adds up to [maxThrows] throws until
 * the estimate converges.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.locateStronghold(
    offsetDistance: Double = 48.0,
    maxThrows: Int = 4,
): StrongholdEstimate? {
    val first = throwAndTrackEye() as? EyeReading.Observed ?: return null
    if (first.isOverhead) return overheadEstimate(body.player.position())
    val firstThrow = first.eyeThrow ?: return null
    val throws = ArrayList<EyeThrow>()
    throws += firstThrow
    if (!walkPerpendicular(firstThrow, offsetDistance)) return null
    while (throws.size < maxThrows && body.player.isAlive) {
        val next = throwAndTrackEye() as? EyeReading.Observed ?: break
        if (next.isOverhead) return overheadEstimate(body.player.position())
        val bearing = next.eyeThrow ?: break
        throws += bearing
        val estimate = StrongholdTriangulation.estimate(throws)
        if (estimate != null && estimate.isConverged) return estimate
        if (throws.size < maxThrows && !walkPerpendicular(bearing, offsetDistance * 0.75)) break
    }
    return StrongholdTriangulation.estimate(throws)
}

/**
 * Scans within [radius] horizontally and [depth] vertically for stronghold end portal frames and computes the 3 by 3
 * portal center; null when no frame blocks are found.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.findEndPortalRoom(radius: Int = 32, depth: Int = 16): EndPortalRoom? {
    val frames = body.level.nearestBlocks(body.player.blockPosition(), radius, depth, 16) { _, state ->
        state.`is`(Blocks.END_PORTAL_FRAME)
    }
    if (frames.isEmpty()) return null
    val centerX = frames.map { it.x }.average().roundToInt()
    val centerY = frames.first().y
    val centerZ = frames.map { it.z }.average().roundToInt()
    return EndPortalRoom(BlockPos(centerX, centerY, centerZ), frames)
}

/**
 * Fills every empty end portal frame (`eye=false`) in the portal room within [radius] using carried eyes of ender;
 * true once the end portal lights.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.fillEndPortal(radius: Int = 32): Boolean {
    val room = findEndPortalRoom(radius) ?: return false
    val level = body.level
    if (room.isLit(level)) return true
    val empty = room.emptyFrames(level).sortedBy { it.distSqr(body.player.blockPosition()) }
    for (frame in empty) {
        val slot = eyeSlot() ?: return false
        val filled = useItemOn(slot, frame, Direction.UP) {
            level.getBlockState(frame).getOptionalValue(BlockStateProperties.EYE) == true
        }
        if (!filled) return false
        if (room.isLit(level)) return true
    }
    return room.isLit(level)
}

/**
 * Walks into an active end portal within [radius] (filling empty frames first when carrying eyes) and waits until
 * the level dimension changes (Overworld -> End or End -> Overworld) or [timeoutTicks] elapses.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.enterEndPortal(radius: Int = 32, timeoutTicks: Int = 120): Boolean {
    val startDimension = body.level.dimension()
    val portal = findActiveEndPortal(radius) ?: run {
        if (startDimension == Level.END || !fillEndPortal(radius)) return false
        if (body.level.dimension() != startDimension) return true
        findActiveEndPortal(radius) ?: return false
    }
    goTo(Vec3.atBottomCenterOf(portal), 0.8)
    if (body.level.dimension() != startDimension) return true
    val timedOut = tickConditional(timeoutTicks) {
        if (body.level.dimension() != startDimension) return@tickConditional true
        walkTo(Vec3.atBottomCenterOf(portal), 0.3)
        !body.player.isAlive
    }
    return !timedOut && body.level.dimension() != startDimension
}

private suspend fun Agent.launchEye(slot: Int, existingIds: Set<Int>): EyeOfEnder? {
    var spawned: EyeOfEnder? = null
    try {
        val hotbar = hold(slot)
        val aim = ViewRotation(body.player.yRot, THROW_PITCH)
        tickConditional(8) {
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(aim, LookPurpose.AIM)
            abs(body.sentRotation.xRot - THROW_PITCH) < 5f
        }
        body.selectHotbarSlot(hotbar)
        body.useItem(InteractionHand.MAIN_HAND)
        body.swing(InteractionHand.MAIN_HAND)
        tickConditional(EYE_SPAWN_WAIT) {
            takeMovement()
            spawned = nearbyEyes().firstOrNull { it.id !in existingIds }
            spawned != null || !body.player.isAlive
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return spawned
}

private suspend fun Agent.trackEyeFlight(eye: EyeOfEnder): Pair<Vec3, Vec3> {
    var start = eye.position()
    var end = start
    var recordedStart = false
    tickUntil { ticks ->
        takeMovement()
        if (!eye.isAlive || eye.isRemoved || !body.player.isAlive || ticks >= EYE_TRACK_LIMIT) return@tickUntil true
        val pos = eye.position()
        if (!recordedStart && ticks >= EYE_SAMPLE_START_TICK) {
            start = pos
            recordedStart = true
        }
        end = pos
        false
    }
    return start to end
}

private suspend fun Agent.walkPerpendicular(bearing: EyeThrow, offsetDistance: Double): Boolean {
    val candidates = StrongholdTriangulation.secondThrowCandidates(bearing, body.player.y, offsetDistance)
    return candidates.any { target -> goTo(target, 3.0) == Ending.ARRIVED }
}

private fun overheadEstimate(pos: Vec3): StrongholdEstimate = StrongholdEstimate(
    x = pos.x,
    z = pos.z,
    chunkX = Mth.floor(pos.x / 16.0),
    chunkZ = Mth.floor(pos.z / 16.0),
    errorRadius = 8.0,
    parallaxDegrees = 90.0,
    throwsUsed = 1,
)

private fun Agent.nearbyEyes(): List<EyeOfEnder> {
    val player = body.player
    return body.level.getEntitiesOfClass(EyeOfEnder::class.java, player.boundingBox.inflate(12.0)) {
        it.isAlive && !it.isRemoved
    }
}

private fun Agent.findActiveEndPortal(radius: Int): BlockPos? =
    body.level.nearestBlocks(body.player.blockPosition(), radius, 16, 1) { _, state ->
        state.`is`(Blocks.END_PORTAL)
    }.firstOrNull()

private fun Agent.eyeSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(Items.ENDER_EYE) }
