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
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.DragonPhase
import net.ccbluex.agent.world.entity.EnderDragon

private const val ZERO_CYCLE_MAX_HEAD_RANGE = 5.5
private const val ZERO_CYCLE_CORE_RANGE = 4.2
private const val ZERO_CYCLE_APPROACH_RANGE = 18.0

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
     * Scans within [radius] of [searchCenter] for an obsidian pillar top suitable for pillar-top zero-cycle bed
     * bombing and returns its bed, shield, and standing ledge coordinates; null when no obsidian pillar top exists.
     */
    @JvmStatic
    @JvmOverloads
    public fun findPillarTopSite(
        level: BlockGetter,
        searchCenter: BlockPos,
        radius: Int = 24,
    ): PillarZeroCycleSite? {
        val obsidian = level.nearestBlocks(searchCenter, radius, 24, 96) { pos, state ->
            state.`is`(Blocks.OBSIDIAN) && level.getBlockState(pos.above()).canBeReplaced()
        }
        val cap = obsidian.firstOrNull { pos -> isPillarCapCenter(level, pos) } ?: return null
        val standSide = Direction.Plane.HORIZONTAL
            .filter { dir ->
                val stand = cap.relative(dir, 2)
                level.getBlockState(stand.below()).isFaceSturdy(level, stand.below(), Direction.UP) &&
                    level.getBlockState(stand).canBeReplaced() &&
                    level.getBlockState(stand.above()).canBeReplaced()
            }
            .minByOrNull { dir -> cap.relative(dir, 2).distSqr(searchCenter) }
            ?: Direction.SOUTH
        val bedFoot = cap.above(1)
        val shield = cap.relative(standSide, 1)
        val stand = cap.relative(standSide, 2)
        return PillarZeroCycleSite(cap, shield, bedFoot, standSide.opposite, stand)
    }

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

    private fun isPillarCapCenter(level: BlockGetter, pos: BlockPos): Boolean {
        if (!level.getBlockState(pos.below()).`is`(Blocks.OBSIDIAN)) return false
        val capObsidian = Direction.Plane.HORIZONTAL.count { dir ->
            level.getBlockState(pos.relative(dir)).`is`(Blocks.OBSIDIAN)
        }
        return capObsidian == 4 &&
            level.getBlockState(pos.above()).canBeReplaced() &&
            level.getBlockState(pos.above(2)).canBeReplaced()
    }
}

/**
 * Executes a pillar-top zero-cycle Ender Dragon bed kill at [site]: positions behind the obsidian blast shield at
 * [PillarZeroCycleSite.standPos], pre-places and pre-aims a bed atop [PillarZeroCycleSite.pillarTop], and chains
 * detonations on every `hurtTime == 0` approach/turn window over the pillar until the dragon dies or beds run out.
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
    ) { _ -> ZeroCycle.shouldDetonateZeroCycleBed(dragon, bedCenter) }
    val dead = !dragon.isAlive || dragon.isDeadOrDying || dragon.phase == DragonPhase.DYING
    return if (dead) {
        DragonResult.Defeated(bedsUsed = bedsUsed, crystalsDestroyed = 0, enteredReturnPortal = false)
    } else {
        DragonResult.Failed("dragon survived zero-cycle after $bedsUsed beds")
    }
}
