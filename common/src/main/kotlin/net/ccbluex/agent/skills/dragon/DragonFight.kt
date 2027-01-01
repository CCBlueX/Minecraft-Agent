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
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.stronghold.enterEndPortal
import net.ccbluex.agent.skills.voidrescue.isFallingFar
import net.ccbluex.agent.skills.voidrescue.landInWater
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.DragonPhase
import net.ccbluex.agent.world.entity.EnderDragon
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemTags
import kotlin.math.hypot

private const val OPTIMAL_BED_HEAD_RANGE = 5.5
private const val FOUNTAIN_SCAN_RADIUS = 32
private const val SITTING_BODY_FALLBACK_TICKS = 18

/**
 * Tuning options for the Ender Dragon fight.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class DragonFightOptions(
    public val skipCrystalsWithBeds: Boolean = true,
    public val minBedsForOneCycle: Int = 5,
    public val maxFightTicks: Int = 6000,
    public val preferZeroCycle: Boolean = false,
    public val minBedsForZeroCycle: Int = 6,
)

/**
 * Bedrock exit fountain geometry for one-cycle bed bombing: [center] is the pillar base, [shieldPos] holds the
 * blast-absorbing obsidian/stone block between player and explosion, [bedFootPos] holds the bed facing [bedFacing]
 * toward the dragon's perch head, and [standPos] is behind the blast shield.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class FountainSite(
    public val center: BlockPos,
    public val shieldPos: BlockPos,
    public val bedFootPos: BlockPos,
    public val bedFacing: Direction,
    public val standPos: BlockPos,
)

/**
 * Result of fighting the Ender Dragon.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface DragonResult {

    /**
     * The dragon was defeated; records [bedsUsed], [crystalsDestroyed], and whether the agent [enteredReturnPortal].
     */
    public data class Defeated(
        public val bedsUsed: Int,
        public val crystalsDestroyed: Int,
        public val enteredReturnPortal: Boolean,
    ) : DragonResult

    /**
     * The fight could not finish; [reason] explains why.
     */
    public data class Failed(public val reason: String) : DragonResult
}

/**
 * Pure geometry and one-cycle bed detonation timing rules for the Ender Dragon fight.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object DragonTactics {

    /**
     * Locates the End exit bedrock fountain near [searchCenter] and computes the blast-shield and bed placement spots
     * for one-cycle bed bombing.
     */
    @JvmStatic
    @JvmOverloads
    public fun findFountain(
        level: BlockGetter,
        searchCenter: BlockPos = BlockPos(0, 64, 0),
        radius: Int = FOUNTAIN_SCAN_RADIUS,
        standNear: BlockPos = searchCenter,
    ): FountainSite? {
        val bedrock = level.nearestBlocks(searchCenter, radius, 24, 64) { _, state ->
            state.`is`(Blocks.BEDROCK)
        }
        val pillarHit = bedrock.firstOrNull { pos ->
            level.getBlockState(pos.above()).`is`(Blocks.BEDROCK) &&
                level.getBlockState(pos.above(2)).`is`(Blocks.BEDROCK)
        } ?: return null
        var topY = pillarHit.y
        while (level.getBlockState(BlockPos(pillarHit.x, topY + 1, pillarHit.z)).`is`(Blocks.BEDROCK)) {
            topY++
        }
        val center = BlockPos(pillarHit.x, topY - 3, pillarHit.z)
        val rimSide = Direction.Plane.HORIZONTAL
            .filter { dir ->
                val stand = center.relative(dir, 4)
                level.getBlockState(stand.below()).isFaceSturdy(level, stand.below(), Direction.UP) &&
                    level.getBlockState(stand).canBeReplaced()
            }
            .minByOrNull { dir -> center.relative(dir, 4).distSqr(standNear) }
            ?: Direction.SOUTH
        val bedFoot = center.relative(rimSide, 2).above(1)
        val shield = center.relative(rimSide, 3)
        val stand = center.relative(rimSide, 4)
        return FountainSite(center, shield, bedFoot, rimSide.opposite, stand)
    }

    /**
     * Whether [dragon] is descending onto or perched on the exit fountain.
     */
    @JvmStatic
    public fun isPerchingOrLanding(dragon: EnderDragon): Boolean =
        dragon.isSitting || dragon.phase == DragonPhase.LANDING || dragon.phase == DragonPhase.LANDING_APPROACH

    /**
     * Whether detonating a bed at [bedCenter] now will deal peak explosion damage to [dragon]'s head without wasting
     * the bed during invulnerability frames (`hurtTime == 0`).
     */
    @JvmStatic
    @JvmOverloads
    public fun shouldDetonateBed(
        dragon: EnderDragon,
        bedCenter: Vec3,
        maxHeadDistance: Double = OPTIMAL_BED_HEAD_RANGE,
    ): Boolean = dragon.isAlive &&
        !dragon.isDeadOrDying &&
        dragon.phase != DragonPhase.DYING &&
        dragon.hurtTime == 0 &&
        dragon.headPosition.distanceTo(bedCenter) <= maxHeadDistance

    /**
     * Total number of beds carried in [inventory].
     */
    @JvmStatic
    public fun bedCount(inventory: Inventory): Int =
        (0 until Inventory.INVENTORY_SIZE).sumOf { slot ->
            val stack = inventory.getItem(slot)
            if (stack.`is`(ItemTags.BEDS)) stack.count else 0
        }
}

/**
 * Fights and kills the Ender Dragon using speedrun one-cycle bed bombing at the 10-tick i-frame boundary (pre-placing
 * the next bed during `hurtTime > 0` and pre-aiming for zero-delay detonation when `hurtTime == 0`) or melee perch
 * strikes otherwise, then enters the return End portal immediately once it opens.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.fightEnderDragon(options: DragonFightOptions = DragonFightOptions()): DragonResult {
    val startTick = ticks
    val playerPos = body.player.blockPosition()
    val initialDragon = findDragon()
    tryAutonomousZeroCycle(options, initialDragon)?.let { return it }
    val crystalsDestroyed = if (!options.skipCrystalsWithBeds ||
        DragonTactics.bedCount(body.player.inventory) < options.minBedsForOneCycle
    ) {
        destroyEndCrystals()
    } else {
        0
    }
    val fountain = findFightFountain(initialDragon, playerPos)
        ?: return DragonResult.Failed("end exit fountain not found")
    return runFountainDragonFight(fountain, startTick, crystalsDestroyed, options.maxFightTicks)
}

private fun Agent.findFightFountain(initialDragon: EnderDragon?, playerPos: BlockPos): FountainSite? {
    val fountainHint = initialDragon?.takeIf { it.isSitting }?.headPosition?.let { BlockPos.containing(it) }
        ?: initialDragon?.fightOrigin?.takeIf { it != BlockPos.ZERO }
    return fountainHint?.let { DragonTactics.findFountain(body.level, it, standNear = playerPos) }
        ?: DragonTactics.findFountain(body.level, playerPos)
        ?: DragonTactics.findFountain(body.level, BlockPos(0, body.player.blockY, 0), standNear = playerPos)
}

private suspend fun Agent.runFountainDragonFight(
    fountain: FountainSite,
    startTick: Long,
    crystalsDestroyed: Int,
    maxFightTicks: Int,
): DragonResult {
    setupBlastShieldAndPreBed(fountain)
    if (body.player.position().distanceTo(Vec3.atBottomCenterOf(fountain.standPos)) > 1.2 &&
        goTo(Vec3.atBottomCenterOf(fountain.standPos), 0.5) != Ending.ARRIVED
    ) {
        return DragonResult.Failed("could not reach fountain rim")
    }
    var bedsUsed = 0
    while (body.player.isAlive && ticks - startTick < maxFightTicks) {
        val dragon = findDragon()
        if (dragon == null || !dragon.isAlive || dragon.isDeadOrDying || dragon.phase == DragonPhase.DYING) {
            return DragonResult.Defeated(bedsUsed, crystalsDestroyed, enterReturnPortal(fountain))
        }
        bedsUsed += tickDragonPhase(dragon, fountain, (maxFightTicks - (ticks - startTick)).toInt())
    }
    return DragonResult.Failed("fight timed out or player died")
}

private suspend fun Agent.tryAutonomousZeroCycle(
    options: DragonFightOptions,
    dragon: EnderDragon?,
): DragonResult? {
    if (!options.preferZeroCycle || dragon == null || DragonTactics.isPerchingOrLanding(dragon)) return null
    if (DragonTactics.bedCount(body.player.inventory) < options.minBedsForZeroCycle) return null
    val ranked = DragonOrbit.rankZeroCyclePillars(body.level, dragon, body.player.blockPosition(), radius = 64)
    val best = ranked.firstOrNull { !it.hasCage } ?: return null
    val res = autonomousZeroCycle(radius = 64, timeoutTicks = options.maxFightTicks.coerceAtMost(800))
    if (res !is DragonResult.Defeated) return null
    val fountain = DragonTactics.findFountain(body.level, best.site.pillarTop, radius = 64)
        ?: DragonTactics.findFountain(body.level, BlockPos(0, body.player.blockY, 0), radius = 64)
    val entered = if (fountain != null) enterReturnPortal(fountain) else enterEndPortal(radius = 32, timeoutTicks = 60)
    return res.copy(enteredReturnPortal = entered)
}

private suspend fun Agent.tickDragonPhase(dragon: EnderDragon, fountain: FountainSite, remainingTicks: Int): Int {
    if (isFallingFar(body.player)) {
        if (!landInWater()) waitTicks(1)
        return 0
    }
    val hasBedReady = DragonTactics.bedCount(body.player.inventory) > 0 ||
        body.level.getBlockState(fountain.bedFootPos).`is`(BlockKind.BED)
    if (hasBedReady && DragonTactics.isPerchingOrLanding(dragon)) {
        return runPerchedBedChain(dragon, fountain, remainingTicks.coerceAtMost(240))
    }
    if (dragon.isSitting) {
        meleePerchedDragon(dragon)
        return 0
    }
    if (body.player.blockPosition().distSqr(fountain.standPos) > 4.0) {
        goTo(Vec3.atBottomCenterOf(fountain.standPos), 0.7)
    } else {
        waitTicks(2)
    }
    return 0
}

private suspend fun Agent.setupBlastShieldAndPreBed(fountain: FountainSite) {
    val standCenter = Vec3.atBottomCenterOf(fountain.standPos)
    if (body.player.position().distanceTo(standCenter) > 0.7) goTo(standCenter, 0.5)
    val bedSupport = fountain.bedFootPos.below()
    val headSupport = fountain.bedFootPos.relative(fountain.bedFacing).below()
    val supports = listOf(headSupport, bedSupport, fountain.shieldPos)
        .filter { body.level.getBlockState(it).canBeReplaced() }
    if (supports.isNotEmpty()) placeFountainSupports(fountain, supports)
    if (body.player.position().distanceTo(standCenter) in 0.55..2.2) {
        stepToFountainStandFast(standCenter)
    }
    if (body.player.position().distanceTo(standCenter) > 0.7) goTo(standCenter, 0.5)
    val dragonPerching = findDragon()?.let(DragonTactics::isPerchingOrLanding) == true
    if (!dragonPerching && !body.level.getBlockState(fountain.bedFootPos).`is`(BlockKind.BED)) {
        bedSlot()?.let { placeDragonBedFast(it, fountain.bedFootPos, fountain.bedFacing) }
    }
}

private suspend fun Agent.stepToFountainStandFast(standCenter: Vec3) {
    tickConditional(12) {
        val delta = standCenter.subtract(body.player.position())
        val hDist = hypot(delta.x, delta.z)
        if (!body.player.isAlive || (hDist <= 0.4 && body.player.onGround())) return@tickConditional true
        body.look(ViewRotation.fromVector(delta), LookPurpose.STEER)
        press(Input.EMPTY.copy(forward = true, sprint = hDist > 0.9), exact = false)
        false
    }
}

private suspend fun Agent.placeFountainSupports(fountain: FountainSite, supports: List<BlockPos>) {
    val remaining = supports.filter { support ->
        if (!body.level.getBlockState(support).canBeReplaced()) return@filter false
        val slot = shieldBlockSlot() ?: return@filter false
        !placeDragonBlockInSight(slot, support)
    }
    if (remaining.isEmpty()) return
    val rimPerch = fountain.shieldPos.above()
    if (!body.level.getBlockState(fountain.shieldPos).canBeReplaced() &&
        body.level.getBlockState(rimPerch).canBeReplaced()
    ) {
        goTo(Vec3.atBottomCenterOf(rimPerch), 0.65)
    }
    for (support in remaining) {
        val slot = shieldBlockSlot() ?: break
        if (body.level.getBlockState(support).canBeReplaced()) placeDragonBlockFast(slot, support)
    }
}

private suspend fun Agent.runPerchedBedChain(
    dragon: EnderDragon,
    fountain: FountainSite,
    limitTicks: Int,
): Int {
    val standCenter = Vec3.atBottomCenterOf(fountain.standPos)
    if (body.player.position().distanceTo(standCenter) > 1.0 && goTo(standCenter, 0.65) != Ending.ARRIVED) return 0
    return driveBedChainLoop(
        dragon = dragon,
        bedPos = fountain.bedFootPos,
        bedFacing = fountain.bedFacing,
        limitTicks = limitTicks,
    ) { waited ->
        val bedCenter = Vec3.atCenterOf(fountain.bedFootPos)
        val sittingFallback = waited >= SITTING_BODY_FALLBACK_TICKS &&
            dragon.isSitting &&
            dragon.hurtTime == 0 &&
            dragon.position().distanceTo(bedCenter) <= OPTIMAL_BED_HEAD_RANGE
        DragonTactics.shouldDetonateBed(dragon, bedCenter) || sittingFallback
    }
}

private suspend fun Agent.meleePerchedDragon(dragon: EnderDragon) {
    val weapon = body.player.inventory.bestSlot(GearScore::weaponScore)
    val targetPoint = dragon.headPosition
    if (body.player.position().distanceTo(targetPoint) > body.maxAttackReach) goTo(targetPoint, 2.5)
    try {
        val hotbar = if (weapon >= 0) hold(weapon) else -1
        val aim = ViewRotation.fromVector(targetPoint.subtract(body.player.eyePosition))
        tickConditional(10) {
            takeMovement()
            if (hotbar >= 0) body.selectHotbarSlot(hotbar)
            body.look(aim, LookPurpose.AIM)
            body.attackStrength >= 0.95f || !dragon.isAlive
        }
        val inReach = body.player.position().distanceTo(targetPoint) <= body.maxAttackReach + 2.0
        if (body.attackStrength >= 0.95f && inReach) body.attack(dragon)
    } finally {
        body.releaseHotbarSlot()
    }
}

private suspend fun Agent.enterReturnPortal(fountain: FountainSite): Boolean {
    var postVanishTicks = 0
    var foundPortal = findReturnPortalCell(fountain)
    if (foundPortal == null) {
        tickConditional(240) {
            foundPortal = findReturnPortalCell(fountain)
            if (foundPortal != null || !body.player.isAlive) return@tickConditional true
            findDragon() == null && ++postVanishTicks >= 8
        }
    }
    if (foundPortal == null) return false
    return enterEndPortal(radius = 12, timeoutTicks = 60)
}

private fun Agent.findReturnPortalCell(fountain: FountainSite): BlockPos? {
    val playerPos = body.player.blockPosition()
    return body.level.nearestBlocks(fountain.center, 6, 4, 16) { _, state ->
        state.`is`(Blocks.END_PORTAL)
    }.minByOrNull { it.distSqr(playerPos) }
}
