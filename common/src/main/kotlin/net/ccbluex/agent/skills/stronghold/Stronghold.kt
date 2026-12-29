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
import net.ccbluex.agent.math.copy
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
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EyeOfEnder
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val EYE_SPAWN_WAIT = 12
private const val EYE_SAMPLE_START_TICK = 4
private const val EYE_SAMPLE_END_TICK = 16
private const val EYE_TRACK_FALLBACK_LIMIT = 28
private const val EYE_FULL_TRACK_LIMIT = 95
private const val MIN_REGRESSION_SPAN = 1.0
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
 * Throws an eye of ender, fits the exact horizontal heading vector over flight ticks 4..16 using 2D total-least-squares
 * regression with zero wasted idle wait, and optionally waits to recover the dropped eye when [recoverDrop] is true.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.throwAndTrackEye(recoverDrop: Boolean = true): EyeReading {
    val slot = eyeSlot() ?: return EyeReading.Failed("no ender eye carried")
    val existing = nearbyEyes().mapTo(HashSet()) { it.id }
    val eye = launchEye(slot, existing) ?: return EyeReading.Failed("no eye of ender spawned")
    val samples = sampleEyeFlight(eye, waitForDrop = recoverDrop)
    val last = samples.lastOrNull() ?: eye.position()
    if (recoverDrop && body.player.isAlive && last.distanceTo(body.player.position()) <= 20.0) {
        pickUpItems(last)
    }
    val overhead = if (recoverDrop && samples.size >= 2) {
        EyeThrow.isOverhead(samples.first(), last)
    } else {
        EyeThrow.isOverheadFlight(samples)
    }
    val bearing = if (overhead) null else EyeThrow.fromSamples(samples)
    return EyeReading.Observed(bearing, overhead, last)
}

/**
 * Locates the stronghold by throwing eyes of ender with zero-wait heading regression over ticks 4..16, overlapping the
 * perpendicular sprint immediately after the first eye launches, and combining throws with the Bayesian stronghold ring
 * prior until the estimate converges.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.locateStronghold(
    offsetDistance: Double = 48.0,
    maxThrows: Int = 4,
): StrongholdEstimate? {
    val first = throwAndTrackFirstWithSprint(offsetDistance) ?: return null
    if (first.isOverhead) return overheadEstimate(body.player.position())
    val firstThrow = first.eyeThrow ?: return null
    val throws = ArrayList<EyeThrow>()
    throws += firstThrow
    while (throws.size < maxThrows && body.player.isAlive) {
        val next = throwAndTrackEye(recoverDrop = false) as? EyeReading.Observed ?: break
        if (next.isOverhead) return overheadEstimate(body.player.position())
        val bearing = next.eyeThrow ?: break
        throws += bearing
        val estimate = StrongholdTriangulation.estimateBayesian(throws)
        if (estimate != null && estimate.isConverged) return estimate
        if (throws.size < maxThrows && !walkPerpendicular(bearing, offsetDistance * 0.75)) break
    }
    return StrongholdTriangulation.estimateBayesian(throws)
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
    val portalCenter = Vec3.atBottomCenterOf(portal)
    if (body.player.position().distanceTo(portalCenter) > 3.5) goTo(portalCenter, 1.6)
    if (body.level.dimension() != startDimension) return true
    val timedOut = tickConditional(timeoutTicks) {
        if (body.level.dimension() != startDimension) return@tickConditional true
        val pos = body.player.position()
        val delta = portalCenter.subtract(pos)
        body.look(ViewRotation.fromVector(delta), LookPurpose.STEER)
        val hLen = hypot(delta.x, delta.z).coerceAtLeast(1.0E-4)
        val ahead = BlockPos.containing(pos.x + delta.x / hLen * 0.85, pos.y + 0.1, pos.z + delta.z / hLen * 0.85)
        val obstacleAhead = !body.level.getBlockState(ahead).getCollisionShape(body.level, ahead).isEmpty
        val jump = (body.player.horizontalCollision || obstacleAhead) && body.player.onGround()
        press(Input.EMPTY.copy(forward = true, jump = jump, sprint = true), exact = false)
        !body.player.isAlive
    }
    return !timedOut && body.level.dimension() != startDimension
}

private suspend fun Agent.throwAndTrackFirstWithSprint(offsetDistance: Double): EyeReading.Observed? {
    val slot = eyeSlot() ?: return null
    val existing = nearbyEyes().mapTo(HashSet()) { it.id }
    val eye = launchEye(slot, existing) ?: return null
    val earlySamples = ArrayList<Vec3>()
    val initialPos = collectEarlyEyeSamples(eye, earlySamples)
    val roughBearing = EyeThrow.fromPositions(initialPos, eye.position())
        ?: return finishOverheadOrSlowEye(eye, earlySamples)
    val effectiveOffset = if (offsetDistance > 0.0) {
        offsetDistance
    } else {
        StrongholdTriangulation.optimalSecondThrowOffset(roughBearing)
    }
    val finalSamples = walkPerpendicularWhileSampling(roughBearing, effectiveOffset, eye, earlySamples)
        ?: return null
    val last = finalSamples.lastOrNull() ?: eye.position()
    val overhead = EyeThrow.isOverheadFlight(finalSamples)
    return EyeReading.Observed(if (overhead) null else EyeThrow.fromSamples(finalSamples), overhead, last)
}

private suspend fun Agent.collectEarlyEyeSamples(eye: EyeOfEnder, samples: MutableList<Vec3>): Vec3 {
    var initialPos = eye.position()
    tickUntil { ticks ->
        takeMovement()
        if (!eye.isAlive || eye.isRemoved || !body.player.isAlive) return@tickUntil true
        val pos = eye.position()
        if (ticks == 0) initialPos = pos
        if (ticks >= EYE_SAMPLE_START_TICK) samples += pos
        val movedEnough = ticks >= EYE_SAMPLE_START_TICK + 2 &&
            hypot(pos.x - initialPos.x, pos.z - initialPos.z) >= 0.55
        movedEnough || ticks >= EYE_SAMPLE_END_TICK
    }
    return initialPos
}

private suspend fun Agent.finishOverheadOrSlowEye(
    eye: EyeOfEnder,
    earlySamples: MutableList<Vec3>,
): EyeReading.Observed {
    val full = completeEyeSamples(eye, earlySamples, startTicks = EYE_SAMPLE_START_TICK + 1)
    val last = full.lastOrNull() ?: eye.position()
    val overhead = EyeThrow.isOverheadFlight(full)
    return EyeReading.Observed(if (overhead) null else EyeThrow.fromSamples(full), overhead, last)
}

private suspend fun Agent.walkPerpendicularWhileSampling(
    roughBearing: EyeThrow,
    offsetDistance: Double,
    eye: EyeOfEnder,
    samples: MutableList<Vec3>,
): List<Vec3>? {
    val candidates = StrongholdTriangulation.secondThrowCandidates(roughBearing, body.player.y, offsetDistance)
    for (target in candidates) {
        var ending: Ending? = null
        var elapsed = EYE_SAMPLE_START_TICK + 2
        navigator.moveTo(target, 3.0) { ending = it }
        try {
            tickUntil {
                if (eye.isAlive && !eye.isRemoved && elapsed <= EYE_SAMPLE_END_TICK) {
                    samples += eye.position()
                }
                elapsed++
                ending != null || !body.player.isAlive || elapsed > 400
            }
        } finally {
            if (ending == null) navigator.stop()
        }
        if (ending == Ending.ARRIVED) return samples
    }
    return null
}

private suspend fun Agent.launchEye(slot: Int, existingIds: Set<Int>): EyeOfEnder? {
    var spawned: EyeOfEnder? = null
    try {
        val hotbar = hold(slot)
        val aim = ViewRotation(body.player.yRot, THROW_PITCH)
        tickConditional(5) {
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(aim, LookPurpose.AIM)
            body.sentRotation.xRot < -5f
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

private suspend fun Agent.sampleEyeFlight(eye: EyeOfEnder, waitForDrop: Boolean): List<Vec3> {
    val samples = ArrayList<Vec3>()
    val limit = if (waitForDrop) EYE_FULL_TRACK_LIMIT else EYE_TRACK_FALLBACK_LIMIT
    tickUntil { ticks ->
        takeMovement()
        if (!eye.isAlive || eye.isRemoved || !body.player.isAlive || ticks >= limit) return@tickUntil true
        val pos = eye.position()
        if (ticks >= EYE_SAMPLE_START_TICK) samples += pos
        if (!waitForDrop && ticks >= EYE_SAMPLE_END_TICK && hasStableHeadingSpan(samples)) return@tickUntil true
        false
    }
    return samples
}

private suspend fun Agent.completeEyeSamples(
    eye: EyeOfEnder,
    samples: MutableList<Vec3>,
    startTicks: Int,
): List<Vec3> {
    tickUntil { delta ->
        takeMovement()
        val ticks = startTicks + delta
        if (!eye.isAlive || eye.isRemoved || !body.player.isAlive || ticks >= EYE_TRACK_FALLBACK_LIMIT) {
            return@tickUntil true
        }
        samples += eye.position()
        ticks >= EYE_SAMPLE_END_TICK && hasStableHeadingSpan(samples)
    }
    return samples
}

private fun hasStableHeadingSpan(samples: List<Vec3>): Boolean {
    if (samples.size < 4) return false
    val first = samples.first()
    val last = samples.last()
    return hypot(last.x - first.x, last.z - first.z) >= MIN_REGRESSION_SPAN ||
        EyeThrow.isOverheadFlight(samples)
}

private suspend fun Agent.walkPerpendicular(bearing: EyeThrow, offsetDistance: Double): Boolean {
    val candidates = StrongholdTriangulation.secondThrowCandidates(bearing, body.player.y, offsetDistance)
    return candidates.any { target -> goTo(target, 3.0) == Ending.ARRIVED }
}

private fun overheadEstimate(pos: Vec3): StrongholdEstimate =
    StrongholdEstimate(pos.x, pos.z, Mth.floor(pos.x / 16.0), Mth.floor(pos.z / 16.0), 8.0, 90.0, 1)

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
