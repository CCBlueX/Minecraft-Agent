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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.stronghold.enterEndPortal
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.DragonPhase
import net.ccbluex.agent.world.entity.EnderDragon
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

private const val DRAGON_SCAN_RANGE = 160.0
private const val OPTIMAL_BED_HEAD_RANGE = 5.5
private const val FOUNTAIN_SCAN_RADIUS = 32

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
            .minByOrNull { dir -> center.relative(dir, 4).distSqr(searchCenter) }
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
 * Fights and kills the Ender Dragon using speedrun one-cycle bed bombing when carrying beds (with blast-shield block
 * setup and i-frame-aware head timing) or melee perch strikes otherwise, then enters the return End portal once it
 * opens.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.fightEnderDragon(options: DragonFightOptions = DragonFightOptions()): DragonResult {
    val startTick = ticks
    var crystalsDestroyed = 0
    val hasOneCycleBeds = DragonTactics.bedCount(body.player.inventory) >= options.minBedsForOneCycle
    if (!options.skipCrystalsWithBeds || !hasOneCycleBeds) {
        crystalsDestroyed = destroyEndCrystals()
    }
    val initialDragon = findDragon()
    val fountainHint = initialDragon?.takeIf { it.isSitting }?.headPosition?.let { BlockPos.containing(it) }
        ?: initialDragon?.fightOrigin?.takeIf { it != BlockPos.ZERO }
    val fountain = fountainHint?.let { DragonTactics.findFountain(body.level, it) }
        ?: DragonTactics.findFountain(body.level, body.player.blockPosition())
        ?: DragonTactics.findFountain(body.level, BlockPos(0, body.player.blockY, 0))
        ?: return DragonResult.Failed("end exit fountain not found")
    if (goTo(Vec3.atBottomCenterOf(fountain.standPos), 1.5) != Ending.ARRIVED) {
        return DragonResult.Failed("could not reach fountain rim")
    }
    setupBlastShield(fountain)
    var bedsUsed = 0
    while (body.player.isAlive && ticks - startTick < options.maxFightTicks) {
        val dragon = findDragon()
        if (dragon == null || !dragon.isAlive || dragon.isDeadOrDying || dragon.phase == DragonPhase.DYING) {
            val entered = enterReturnPortal(fountain)
            return DragonResult.Defeated(bedsUsed, crystalsDestroyed, entered)
        }
        bedsUsed += tickDragonPhase(dragon, fountain)
    }
    return DragonResult.Failed("fight timed out or player died")
}

private suspend fun Agent.tickDragonPhase(dragon: EnderDragon, fountain: FountainSite): Int {
    if (EndRecovery.isDangerousFall(body.player, body.level)) {
        recoverFromDragonKnockback(fountain.center)
        return 0
    }
    if (DragonTactics.bedCount(body.player.inventory) > 0 && DragonTactics.isPerchingOrLanding(dragon)) {
        if (executeBedBlast(dragon, fountain)) return 1
        return 0
    }
    if (dragon.isSitting) {
        meleePerchedDragon(dragon)
        return 0
    }
    if (body.player.blockPosition().distSqr(fountain.standPos) > 9.0) {
        goTo(Vec3.atBottomCenterOf(fountain.standPos), 1.5)
    } else {
        waitTicks(4)
    }
    return 0
}

private suspend fun Agent.setupBlastShield(fountain: FountainSite) {
    val bedSupport = fountain.bedFootPos.below()
    val headSupport = fountain.bedFootPos.relative(fountain.bedFacing).below()
    for (support in listOf(headSupport, bedSupport, fountain.shieldPos)) {
        if (!body.level.getBlockState(support).canBeReplaced()) continue
        val slot = shieldBlockSlot() ?: break
        placeBlock(slot, support)
    }
    goTo(Vec3.atBottomCenterOf(fountain.standPos), 0.7)
}

private suspend fun Agent.executeBedBlast(dragon: EnderDragon, fountain: FountainSite): Boolean {
    if (!ensureBedPlaced(fountain)) return false
    val level = body.level
    val bedPos = fountain.bedFootPos
    val bedCenter = Vec3.atCenterOf(bedPos)
    var waited = 0
    val timedOut = tickConditional(80) {
        waited++
        takeMovement()
        val sittingBodyReady = waited >= 25 &&
            dragon.isSitting &&
            dragon.hurtTime == 0 &&
            dragon.position().distanceTo(bedCenter) <= OPTIMAL_BED_HEAD_RANGE
        !body.player.isAlive || !dragon.isAlive || !level.getBlockState(bedPos).`is`(BlockKind.BED) ||
            DragonTactics.shouldDetonateBed(dragon, bedCenter) || sittingBodyReady
    }
    if (timedOut || !level.getBlockState(bedPos).`is`(BlockKind.BED)) return false
    val hit = aimAt(bedPos, Direction.UP) ?: aimAt(bedPos) ?: return false
    navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
    body.swing(InteractionHand.MAIN_HAND)
    tickConditional(10) { !level.getBlockState(bedPos).`is`(BlockKind.BED) || !body.player.isAlive }
    return !level.getBlockState(bedPos).`is`(BlockKind.BED)
}

private suspend fun Agent.ensureBedPlaced(fountain: FountainSite): Boolean {
    val standCenter = Vec3.atBottomCenterOf(fountain.standPos)
    if (body.player.position().distanceTo(standCenter) > 1.0 && goTo(standCenter, 0.7) != Ending.ARRIVED) {
        return false
    }
    if (body.level.getBlockState(fountain.bedFootPos).`is`(BlockKind.BED)) return true
    val bedSlot = bedSlot() ?: return false
    return placeBedAt(bedSlot, fountain.bedFootPos, fountain.bedFacing)
}

private suspend fun Agent.placeBedAt(bedSlot: Int, foot: BlockPos, facing: Direction): Boolean {
    val yaw = ViewRotation.fromVector(facing.unitVec3).yRot
    tickConditional(6) {
        takeMovement()
        body.look(ViewRotation(yaw, body.player.xRot), LookPurpose.AIM)
        abs(Mth.wrapDegrees(body.sentRotation.yRot - yaw)) < 15f
    }
    return placeBlock(bedSlot, foot)
}

private suspend fun Agent.meleePerchedDragon(dragon: EnderDragon) {
    val weapon = body.player.inventory.bestSlot(GearScore::weaponScore)
    val targetPoint = dragon.headPosition
    if (body.player.position().distanceTo(targetPoint) > body.maxAttackReach) {
        goTo(targetPoint, 2.5)
    }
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
        if (body.attackStrength >= 0.95f && inReach) {
            body.attack(dragon)
        }
    } finally {
        body.releaseHotbarSlot()
    }
}

private suspend fun Agent.enterReturnPortal(fountain: FountainSite): Boolean {
    tickConditional(240) {
        val portals = body.level.nearestBlocks(fountain.center, 6, 4, 1) { _, state ->
            state.`is`(Blocks.END_PORTAL)
        }
        !body.player.isAlive || portals.isNotEmpty()
    }
    return enterEndPortal(radius = 12, timeoutTicks = 80)
}

private fun Agent.findDragon(): EnderDragon? {
    val pos = body.player.position()
    val box = AABB(
        pos.x - DRAGON_SCAN_RANGE,
        -64.0,
        pos.z - DRAGON_SCAN_RANGE,
        pos.x + DRAGON_SCAN_RANGE,
        256.0,
        pos.z + DRAGON_SCAN_RANGE,
    )
    return body.level.getEntitiesOfClass(EnderDragon::class.java, box) { it.isAlive }.firstOrNull()
}

private fun Agent.shieldBlockSlot(): Int? {
    val inventory = body.player.inventory
    val obsidian = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inventory.getItem(it).`is`(Items.OBSIDIAN) }
    if (obsidian != null) return obsidian
    return (0 until Inventory.INVENTORY_SIZE).firstOrNull { isBuildingBlock(inventory.getItem(it)) }
}

private fun Agent.bedSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(ItemTags.BEDS) }
