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
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.meetsFluidSource
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

private const val MLG_REACH = 4.2
private const val PEARL_SPEED = 1.5
private const val PEARL_GRAVITY = 0.03
private const val FALL_VELOCITY_THRESHOLD = -0.35
private const val SAFE_FALL_HEIGHT = 4

/**
 * Fall and void-knockback detection plus landing-ground lookup for End Dragon fight recovery.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object EndRecovery {

    /**
     * Highest sturdy dry block directly under [pos] within [maxDepth] blocks; null when over the End void.
     */
    @JvmStatic
    @JvmOverloads
    public fun groundBelow(level: BlockGetter, pos: BlockPos, maxDepth: Int = 64): BlockPos? {
        for (dy in 1..maxDepth) {
            val probe = pos.below(dy)
            val state = level.getBlockState(probe)
            if (state.isFaceSturdy(level, probe, Direction.UP) && state.fluidState.isEmpty) return probe
        }
        return null
    }

    /**
     * Whether [player] is falling fast enough to risk lethal fall damage or a void drop in [level].
     */
    @JvmStatic
    public fun isDangerousFall(player: Player, level: BlockGetter): Boolean {
        if (player.onGround() || player.isInWater || player.isFallFlying) return false
        if (player.deltaMovement.y > FALL_VELOCITY_THRESHOLD && player.fallDistance < 3.5) return false
        val feet = player.blockPosition()
        val ground = groundBelow(level, feet) ?: return true
        return feet.y - ground.y > SAFE_FALL_HEIGHT || player.fallDistance >= 3.5
    }

    /**
     * Computes a safe End island landing target for an emergency ender pearl throw when flung away from [islandCenter].
     */
    @JvmStatic
    @JvmOverloads
    public fun safePearlTarget(
        level: BlockGetter,
        playerPos: Vec3,
        islandCenter: BlockPos = BlockPos(0, 64, 0),
    ): Vec3 {
        val ground = groundBelow(level, BlockPos.containing(playerPos))
        if (ground != null) return Vec3(ground.x + 0.5, ground.y + 1.0, ground.z + 0.5)
        return Vec3(islandCenter.x + 0.5, islandCenter.y + 1.0, islandCenter.z + 0.5)
    }
}

/**
 * Performs a water-bucket MLG clutch while falling toward solid ground: looks straight down, places water just before
 * impact to cancel fall damage, and scoops the water back into the bucket once safely landed.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.waterBucketMlg(timeoutTicks: Int = 80): Boolean {
    val waterSlot = inventorySlotOf(Items.WATER_BUCKET) ?: return false
    var waterPlacedAt: BlockPos? = null
    try {
        val hotbar = hold(waterSlot)
        tickUntil { elapsed ->
            val player = body.player
            if (!player.isAlive || elapsed >= timeoutTicks) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation(player.yRot, 89.5f), LookPurpose.STEER)
            if (player.onGround() || (waterPlacedAt != null && player.isInWater)) return@tickUntil true
            if (waterPlacedAt == null) waterPlacedAt = tryPlaceMlgWater()
            false
        }
    } finally {
        body.releaseHotbarSlot()
    }
    val placed = waterPlacedAt ?: return body.player.onGround()
    scoopMlgWater(placed)
    return body.player.isAlive && (body.player.onGround() || body.player.isInWater)
}

@OptIn(ExperimentalAgentApi::class)
private fun Agent.tryPlaceMlgWater(): BlockPos? {
    val player = body.player
    val ground = EndRecovery.groundBelow(body.level, player.blockPosition()) ?: return null
    if (player.eyePosition.y - (ground.y + 1.0) > MLG_REACH) return null
    sentHit(ground, Direction.UP) ?: return null
    if (!body.useItem(InteractionHand.MAIN_HAND)) return null
    body.swing(InteractionHand.MAIN_HAND)
    return ground.above()
}

/**
 * Throws a carried ender pearl back toward solid End island ground around [islandCenter] to recover from a dragon void
 * fling or high fall.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.enderPearlRescue(
    islandCenter: BlockPos = BlockPos(0, 64, 0),
    timeoutTicks: Int = 60,
): Boolean {
    val pearlSlot = inventorySlotOf(Items.ENDER_PEARL) ?: return false
    val player = body.player
    val target = EndRecovery.safePearlTarget(body.level, player.position(), islandCenter)
    val rotation = EndCrystals.ballisticRotation(
        body.level,
        player.eyePosition,
        target,
        PEARL_SPEED,
        PEARL_GRAVITY,
    ) ?: ViewRotation.fromVector(target.subtract(player.eyePosition))
    val beforePearls = player.inventory.countItem(Items.ENDER_PEARL)
    try {
        val hotbar = hold(pearlSlot)
        tickConditional(8) {
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(rotation, LookPurpose.STEER)
            !player.isAlive || abs(body.sentRotation.xRot - rotation.xRot) < 5f
        }
        body.selectHotbarSlot(hotbar)
        body.look(rotation, LookPurpose.STEER)
        body.useItem(InteractionHand.MAIN_HAND)
        body.swing(InteractionHand.MAIN_HAND)
    } finally {
        body.releaseHotbarSlot()
    }
    if (player.inventory.countItem(Items.ENDER_PEARL) >= beforePearls) return false
    tickConditional(timeoutTicks) {
        takeMovement()
        !player.isAlive || player.onGround()
    }
    return player.isAlive && player.onGround()
}

/**
 * Automatic dragon knockback & void-fling recovery: uses [enderPearlRescue] when knocked over the End void, or
 * [waterBucketMlg] (falling back to [enderPearlRescue]) when falling toward solid End stone.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.recoverFromDragonKnockback(islandCenter: BlockPos = BlockPos(0, 64, 0)): Boolean {
    val player = body.player
    if (!EndRecovery.isDangerousFall(player, body.level)) return false
    val overVoid = EndRecovery.groundBelow(body.level, player.blockPosition()) == null
    return if (overVoid) {
        enderPearlRescue(islandCenter)
    } else {
        waterBucketMlg() || enderPearlRescue(islandCenter)
    }
}

private suspend fun Agent.scoopMlgWater(waterPos: BlockPos) {
    if (body.level.getFluidState(waterPos).type != Fluid.WATER) return
    val bucket = inventorySlotOf(Items.BUCKET) ?: return
    val point = Vec3.atCenterOf(waterPos)
    try {
        val hotbar = hold(bucket)
        tickUntil { elapsed ->
            if (!body.player.isAlive || elapsed >= 20) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.STEER)
            if (elapsed % 2 == 0 && meetsFluidSource(waterPos)) body.useItem(InteractionHand.MAIN_HAND)
            body.player.inventory.countItem(Items.WATER_BUCKET) > 0
        }
    } finally {
        body.releaseHotbarSlot()
    }
}

private fun Agent.inventorySlotOf(item: Item): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(item) }

/**
 * Nearest open ground block beside the obsidian pillar of [crystalPos] with clear headroom to pillar up.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.findPillarClimbSpot(crystalPos: BlockPos): BlockPos? {
    val level = body.level
    val groundY = body.player.blockY
    val candidates = ArrayList<Pair<Int, BlockPos>>()
    for (dir in Direction.Plane.HORIZONTAL) {
        for (dist in 2..4) {
            val base = BlockPos(crystalPos.x + dir.stepX * dist, groundY, crystalPos.z + dir.stepZ * dist)
            val floor = base.below()
            val solid = level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
            val clear = (0..(crystalPos.y - groundY).coerceAtLeast(2)).all { dy ->
                level.getBlockState(base.above(dy)).canBeReplaced()
            }
            if (solid && clear) candidates += dist to base
        }
    }
    val playerPos = body.player.blockPosition()
    return candidates
        .minWithOrNull(compareBy<Pair<Int, BlockPos>> { it.first }.thenBy { it.second.distSqr(playerPos) })
        ?.second
}

/**
 * Places a blast-absorbing block in front of the player's feet between them and [crystalPos].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.placeCrystalBlastShield(crystalPos: BlockPos) {
    val feet = body.player.blockPosition()
    val toward = Vec3.atCenterOf(crystalPos).subtract(Vec3.atCenterOf(feet))
    val dir = if (abs(toward.x) >= abs(toward.z)) {
        if (toward.x >= 0.0) Direction.EAST else Direction.WEST
    } else {
        if (toward.z >= 0.0) Direction.SOUTH else Direction.NORTH
    }
    val shieldPos = feet.relative(dir)
    if (!body.level.getBlockState(shieldPos).canBeReplaced()) return
    val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { isBuildingBlock(body.player.inventory.getItem(it)) }
        ?: return
    placeBlock(slot, shieldPos)
}

/**
 * Steps off an obsidian pillar top away from [crystalPos] and catches the fall with a water-bucket MLG or pearl.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.descendPillarSafely(crystalPos: BlockPos) {
    val playerPos = body.player.position()
    val away = Vec3(playerPos.x - (crystalPos.x + 0.5), 0.0, playerPos.z - (crystalPos.z + 0.5))
    val stepDir = if (away.lengthSqr() > 0.01) away.normalize() else Vec3(-1.0, 0.0, 0.0)
    val edge = playerPos.add(stepDir.scale(2.5))
    tickConditional(20) {
        if (!body.player.isAlive || !body.player.onGround()) return@tickConditional true
        val move = getDirectionalInputTowards(edge.subtract(body.player.position()), body.inputYRot)
        press(move, exact = false)
        false
    }
    if (!body.player.onGround()) {
        waterBucketMlg() || enderPearlRescue()
    }
}
