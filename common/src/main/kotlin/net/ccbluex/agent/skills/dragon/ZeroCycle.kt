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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.DragonPhase
import net.ccbluex.agent.world.entity.EnderDragon
import kotlin.math.hypot

private const val ZERO_CYCLE_MAX_HEAD_RANGE = 5.5
private const val ZERO_CYCLE_CORE_RANGE = 4.2
private const val ZERO_CYCLE_APPROACH_RANGE = 18.0
private const val MAX_PILLAR_CLIMB_BLOCKS = 24

/**
 * Obsidian pillar-top bed-bombing geometry for a zero-cycle dragon kill: [pillarTop] is the obsidian cap center,
 * [shieldPos] sits between bed explosion and player, [bedFootPos] holds the bed facing [bedFacing] across the pillar
 * top, and [standPos] is the protected standing perch beside [shieldPos].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class PillarZeroCycleSite(
    public val pillarTop: BlockPos,
    public val shieldPos: BlockPos,
    public val bedFootPos: BlockPos,
    public val bedFacing: Direction,
    public val standPos: BlockPos,
)

/**
 * Pure obsidian pillar-top detection and flyby approach/closest-point timing rules for zero-cycle Ender Dragon kills.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object ZeroCycle {

    /**
     * Scans within [radius] of [searchCenter] for all obsidian pillar tops suitable for zero-cycle bed bombing.
     */
    @JvmStatic
    @JvmOverloads
    public fun findAllPillarTopSites(
        level: BlockGetter,
        searchCenter: BlockPos,
        radius: Int = 64,
    ): List<PillarZeroCycleSite> {
        val obsidian = level.nearestBlocks(searchCenter, radius, 48, 256) { pos, state ->
            state.`is`(Blocks.OBSIDIAN) && isCapSurfaceTop(level, pos)
        }.sortedByDescending { it.y }
        val caps = ArrayList<BlockPos>()
        for (pos in obsidian) {
            if (!isPillarCapCenter(level, pos)) continue
            if (caps.none { it.distSqr(pos) <= 9.0 }) caps += pos
        }
        return caps.map { cap -> buildPillarSite(level, cap, searchCenter) }
    }

    /**
     * Scans within [radius] of [searchCenter] for an obsidian pillar top suitable for pillar-top zero-cycle bed
     * bombing and returns its bed, shield, and standing ledge coordinates; null when no obsidian pillar top exists.
     */
    @JvmStatic
    @JvmOverloads
    public fun findPillarTopSite(
        level: BlockGetter,
        searchCenter: BlockPos,
        radius: Int = 24,
    ): PillarZeroCycleSite? = findAllPillarTopSites(level, searchCenter, radius).firstOrNull()

    /**
     * Selects the optimal front/back obsidian pillar for autonomous zero-cycle based on [dragon]'s 24-node orbit
     * heading, arrival ETA, iron-bar cage absence, and climb distance from [searchCenter].
     */
    @JvmStatic
    @JvmOverloads
    public fun findBestPillarSite(
        level: BlockGetter,
        dragon: EnderDragon,
        searchCenter: BlockPos,
        radius: Int = 64,
    ): PillarZeroCycleSite? = DragonOrbit.rankZeroCyclePillars(level, dragon, searchCenter, radius).firstOrNull()?.site

    /**
     * Extrapolates [dragon]'s head position [ticksAhead] ticks forward using its current velocity vector.
     */
    @JvmStatic
    @JvmOverloads
    public fun predictHeadPosition(dragon: EnderDragon, ticksAhead: Int = 1): Vec3 =
        dragon.headPosition.add(dragon.deltaMovement.scale(ticksAhead.toDouble()))

    /**
     * Whether [dragon] is flying toward or turning directly over [bedCenter] within [approachRadius].
     */
    @JvmStatic
    @JvmOverloads
    public fun isApproachingPillar(
        dragon: EnderDragon,
        bedCenter: Vec3,
        approachRadius: Double = ZERO_CYCLE_APPROACH_RANGE,
    ): Boolean {
        if (!dragon.isAlive || dragon.isDeadOrDying || dragon.phase == DragonPhase.DYING) return false
        val toBed = bedCenter.subtract(dragon.headPosition)
        val dist = toBed.length()
        if (dist > approachRadius) return false
        if (dist <= ZERO_CYCLE_MAX_HEAD_RANGE + 0.5) return true
        val vel = dragon.deltaMovement
        return vel.x * toBed.x + vel.z * toBed.z > 0.0
    }

    /**
     * Whether detonating a pillar-top bed at [bedCenter] on this tick strikes [dragon]'s head at peak damage without
     * wasting i-frames (`hurtTime == 0`): fires inside the core blast radius or at the exact closest-point-of-approach
     * tick where the dragon's head begins turning away.
     */
    @JvmStatic
    @JvmOverloads
    public fun shouldDetonateZeroCycleBed(
        dragon: EnderDragon,
        bedCenter: Vec3,
        maxHeadDistance: Double = ZERO_CYCLE_MAX_HEAD_RANGE,
    ): Boolean {
        if (!dragon.isAlive || dragon.isDeadOrDying || dragon.phase == DragonPhase.DYING) return false
        if (dragon.hurtTime != 0) return false
        val currentDist = dragon.headPosition.distanceTo(bedCenter)
        if (currentDist > maxHeadDistance) return false
        if (currentDist <= ZERO_CYCLE_CORE_RANGE) return true
        val nextDist = predictHeadPosition(dragon, ticksAhead = 1).distanceTo(bedCenter)
        return nextDist >= currentDist - 0.05
    }

    private fun buildPillarSite(level: BlockGetter, cap: BlockPos, searchCenter: BlockPos): PillarZeroCycleSite {
        val standSide = Direction.Plane.HORIZONTAL
            .filter { dir ->
                val stand = cap.relative(dir, 2)
                level.getBlockState(stand.below()).isFaceSturdy(level, stand.below(), Direction.UP) &&
                    level.getBlockState(stand).canBeReplaced() &&
                    level.getBlockState(stand.above()).canBeReplaced()
            }
            .minByOrNull { dir -> cap.relative(dir, 2).distSqr(searchCenter) }
            ?: Direction.Plane.HORIZONTAL.minByOrNull { dir -> cap.relative(dir, 2).distSqr(searchCenter) }
            ?: Direction.SOUTH
        val bedFoot = cap.above(1)
        val shield = cap.relative(standSide, 1)
        val stand = cap.relative(standSide, 2)
        return PillarZeroCycleSite(cap, shield, bedFoot, standSide.opposite, stand)
    }

    private fun isCapSurfaceTop(level: BlockGetter, pos: BlockPos): Boolean {
        val above = level.getBlockState(pos.above())
        return above.canBeReplaced() || above.`is`(Blocks.IRON_BARS) || above.`is`(Blocks.BEDROCK)
    }

    private fun isPillarCapCenter(level: BlockGetter, pos: BlockPos): Boolean {
        if (!level.getBlockState(pos.below()).`is`(Blocks.OBSIDIAN)) return false
        val capObsidian = Direction.Plane.HORIZONTAL.count { dir ->
            level.getBlockState(pos.relative(dir)).`is`(Blocks.OBSIDIAN)
        }
        val above2 = level.getBlockState(pos.above(2))
        return capObsidian == 4 &&
            isCapSurfaceTop(level, pos) &&
            (above2.canBeReplaced() || above2.`is`(Blocks.IRON_BARS))
    }
}

/**
 * Autonomous zero-cycle Ender Dragon kill: predicts the dragon's 24-node orbit via [DragonOrbit.rankZeroCyclePillars],
 * selects the optimal front/back obsidian pillar, climbs to its perch while pre-building the blast shield, and chains
 * pillar-top beds while dodging `AreaEffectCloud` breath pools without aborting the cycle.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.autonomousZeroCycle(
    radius: Int = 64,
    timeoutTicks: Int = 600,
): DragonResult {
    val dragon = findDragon() ?: return DragonResult.Failed("no ender dragon found for autonomous zero-cycle")
    val site = ZeroCycle.findBestPillarSite(body.level, dragon, body.player.blockPosition(), radius)
        ?: return DragonResult.Failed("no suitable obsidian pillar top within $radius blocks")
    if (!climbToZeroCyclePerch(site)) {
        return DragonResult.Failed("could not climb to zero-cycle pillar perch ${site.standPos}")
    }
    return executeZeroCycle(site, timeoutTicks)
}

/**
 * Executes a pillar-top zero-cycle Ender Dragon bed kill at [site]: positions behind the obsidian blast shield at
 * [PillarZeroCycleSite.standPos], pre-places and pre-aims a bed atop [PillarZeroCycleSite.pillarTop], dodges any
 * active `AreaEffectCloud` dragon breath pool onto an adjacent safe ledge cell without aborting, and chains
 * detonations on every `hurtTime == 0` approach/turn window until the dragon dies or beds run out.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.executeZeroCycle(
    site: PillarZeroCycleSite,
    timeoutTicks: Int = 600,
): DragonResult {
    val dragon = findDragon() ?: return DragonResult.Failed("no ender dragon found for zero-cycle")
    val standCenter = Vec3.atBottomCenterOf(site.standPos)
    if (body.player.position().distanceTo(standCenter) > 1.0 && goTo(standCenter, 0.7) != Ending.ARRIVED) {
        return DragonResult.Failed("could not reach zero-cycle pillar perch ${site.standPos}")
    }
    if (body.level.getBlockState(site.shieldPos).canBeReplaced()) {
        shieldBlockSlot()?.let { placeDragonBlockFast(it, site.shieldPos) }
    }
    val bedSupport = site.bedFootPos.below()
    if (body.level.getBlockState(bedSupport).canBeReplaced()) {
        shieldBlockSlot()?.let { placeDragonBlockFast(it, bedSupport) }
    }
    if (!body.level.getBlockState(site.bedFootPos).`is`(BlockKind.BED)) {
        bedSlot()?.let { placeDragonBedFast(it, site.bedFootPos, site.bedFacing) }
    }
    val bedCenter = Vec3.atCenterOf(site.bedFootPos)
    val bedsUsed = driveBedChainLoop(
        dragon = dragon,
        bedPos = site.bedFootPos,
        bedFacing = site.bedFacing,
        limitTicks = timeoutTicks,
        onTick = { dodgeBreathCloudOnPillar(site) },
    ) { _ -> ZeroCycle.shouldDetonateZeroCycleBed(dragon, bedCenter) }
    val dead = !dragon.isAlive || dragon.isDeadOrDying || dragon.phase == DragonPhase.DYING
    return if (dead) {
        DragonResult.Defeated(bedsUsed = bedsUsed, crystalsDestroyed = 0, enteredReturnPortal = false)
    } else {
        DragonResult.Failed("dragon survived zero-cycle after $bedsUsed beds")
    }
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.climbToZeroCyclePerch(site: PillarZeroCycleSite): Boolean {
    val standCenter = Vec3.atBottomCenterOf(site.standPos)
    if (body.player.position().distanceTo(standCenter) <= 1.0) return true
    if (goTo(standCenter, 0.7) == Ending.ARRIVED) return true
    val base = findClimbBase(site.standPos)
    if (goTo(Vec3.atBottomCenterOf(base), 0.7) != Ending.ARRIVED) return false
    var climbed = 0
    while (body.player.blockY < site.standPos.y && body.player.isAlive && climbed < MAX_PILLAR_CLIMB_BLOCKS) {
        val nextUnder = body.player.blockPosition()
        val slot = shieldBlockSlot() ?: return false
        if (!jumpPlaceBlockUnder(slot, nextUnder)) break
        climbed++
        if (site.shieldPos.distSqr(body.player.blockPosition()) <= 16.0 &&
            body.level.getBlockState(site.shieldPos).canBeReplaced()
        ) {
            shieldBlockSlot()?.let { placeDragonBlockInSight(it, site.shieldPos) }
        }
    }
    if (body.player.blockY >= site.standPos.y && body.player.position().distanceTo(standCenter) > 0.8) {
        goTo(standCenter, 0.7)
    }
    return body.player.position().distanceTo(standCenter) <= 1.5
}

private suspend fun Agent.jumpPlaceBlockUnder(slot: Int, underPos: BlockPos): Boolean {
    tickConditional(8) {
        body.look(ViewRotation(body.player.yRot, 88f), LookPurpose.AIM)
        press(Input.EMPTY.copy(jump = true), exact = false)
        body.player.y >= underPos.y + 1.02 || !body.player.isAlive
    }
    return placeDragonBlockInSight(slot, underPos)
}

private fun Agent.findClimbBase(target: BlockPos): BlockPos {
    val direct = findColumnGround(target)
    if (direct.y <= body.player.blockY + 1) return direct
    val playerPos = body.player.blockPosition()
    val open = (1..2).flatMap { r -> Direction.Plane.HORIZONTAL.map { findColumnGround(target.relative(it, r)) } }
        .filter { it.y <= playerPos.y + 1 }
    return open.minByOrNull { it.distSqr(playerPos) } ?: direct
}

private fun Agent.findColumnGround(target: BlockPos): BlockPos {
    val level = body.level
    var y = target.y
    while (y > level.minY + 1 && level.getBlockState(BlockPos(target.x, y - 1, target.z)).canBeReplaced()) {
        y--
    }
    return BlockPos(target.x, y, target.z)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.dodgeBreathCloudOnPillar(site: PillarZeroCycleSite) {
    if (!DragonOrbit.isBreathHazard(body.level, body.player.position())) return
    val safe = DragonOrbit.safeDodgeStand(body.level, site) ?: return
    val target = Vec3.atBottomCenterOf(safe)
    tickConditional(10) {
        val delta = target.subtract(body.player.position())
        val hDist = hypot(delta.x, delta.z)
        if (!body.player.isAlive || hDist <= 0.35 || !DragonOrbit.isBreathHazard(body.level, body.player.position())) {
            return@tickConditional true
        }
        body.look(ViewRotation.fromVector(delta), LookPurpose.STEER)
        val jump = safe.y > body.player.blockY && body.player.onGround()
        press(Input.EMPTY.copy(forward = true, jump = jump, sprint = hDist > 0.8), exact = false)
        false
    }
}
