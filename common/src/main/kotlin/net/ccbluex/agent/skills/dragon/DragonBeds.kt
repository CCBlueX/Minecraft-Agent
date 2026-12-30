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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.DragonPhase
import net.ccbluex.agent.world.entity.EnderDragon
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

private const val DRAGON_SCAN_RANGE = 160.0

private class BedChainState(
    val bedPos: BlockPos,
    val support: BlockPos,
    val bedYaw: Float,
    var bedsDetonated: Int = 0,
    var waitingForBlast: Boolean = false,
    var waited: Int = 0,
    var activeHotbar: Int = -1,
)

/**
 * Shared 10-tick i-frame bed-chaining loop used by perched one-cycle and pillar-top zero-cycle dragon fights:
 * immediately places the next bed while `hurtTime > 0`, pre-aims at its top face, and fires on the tick [shouldFire]
 * holds.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.driveBedChainLoop(
    dragon: EnderDragon,
    bedPos: BlockPos,
    bedFacing: Direction,
    limitTicks: Int,
    onTick: (suspend () -> Unit)? = null,
    shouldFire: (waitedTicks: Int) -> Boolean,
): Int {
    val state = BedChainState(bedPos, bedPos.below(), ViewRotation.fromVector(bedFacing.unitVec3).yRot)
    var elapsed = 0
    try {
        while (!isBedChainDone(dragon, elapsed, limitTicks)) {
            onTick?.invoke()
            takeMovement()
            if (!stepBedChainTick(dragon, state, shouldFire)) break
            waitTicks(1)
            elapsed++
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return state.bedsDetonated
}

private suspend fun Agent.stepBedChainTick(
    dragon: EnderDragon,
    state: BedChainState,
    shouldFire: (waitedTicks: Int) -> Boolean,
): Boolean {
    val bedPresent = body.level.getBlockState(state.bedPos).`is`(BlockKind.BED)
    if (state.waitingForBlast && !bedPresent) {
        state.bedsDetonated++
        state.waitingForBlast = false
        state.waited = 0
    }
    return when {
        state.waitingForBlast -> {
            aimBedTarget(state.bedPos, state.activeHotbar)
            true
        }
        !bedPresent -> placeNextBed(state)
        else -> aimAndMaybeDetonate(dragon, state, shouldFire)
    }
}

private suspend fun Agent.placeNextBed(state: BedChainState): Boolean {
    val slot = bedSlot() ?: return false
    state.activeHotbar = ensureBedSlotHeld(state.activeHotbar, slot)
    tryPlaceBedTick(state.support, state.bedPos, state.bedYaw, state.activeHotbar)
    return true
}

private fun Agent.aimAndMaybeDetonate(
    dragon: EnderDragon,
    state: BedChainState,
    shouldFire: (waitedTicks: Int) -> Boolean,
): Boolean {
    state.waited++
    val hit = aimBedTarget(state.bedPos, state.activeHotbar)
    return if (hit != null && shouldFire(state.waited)) triggerAimedBed(dragon, hit, state) else true
}

private fun Agent.triggerAimedBed(dragon: EnderDragon, hit: BlockHitResult, state: BedChainState): Boolean {
    if (!detonateAimedBed(hit, state.bedPos)) {
        state.waitingForBlast = true
        return true
    }
    state.bedsDetonated++
    state.waited = 0
    return !isDragonDying(dragon)
}

private fun isDragonDying(dragon: EnderDragon): Boolean =
    !dragon.isAlive || dragon.isDeadOrDying || dragon.phase == DragonPhase.DYING

private fun Agent.isBedChainDone(dragon: EnderDragon, elapsed: Int, limitTicks: Int): Boolean =
    !body.player.isAlive || !dragon.isAlive || dragon.isDeadOrDying ||
        dragon.phase == DragonPhase.DYING || elapsed >= limitTicks ||
        EndRecovery.isDangerousFall(body.player, body.level)

private fun Agent.detonateAimedBed(hit: BlockHitResult, bedPos: BlockPos): Boolean {
    navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
    body.swing(InteractionHand.MAIN_HAND)
    return !body.level.getBlockState(bedPos).`is`(BlockKind.BED)
}

private suspend fun Agent.ensureBedSlotHeld(currentHotbar: Int, slot: Int): Int {
    if (currentHotbar in 0 until Inventory.SELECTION_SIZE &&
        body.player.inventory.getItem(currentHotbar).`is`(ItemTags.BEDS)
    ) {
        body.selectHotbarSlot(currentHotbar)
        return currentHotbar
    }
    return hold(slot)
}

private fun Agent.tryPlaceBedTick(support: BlockPos, bedPos: BlockPos, bedYaw: Float, hotbar: Int) {
    body.selectHotbarSlot(hotbar)
    val point = seenPoint(support, Direction.UP)
    val targetRot = point?.let { ViewRotation.fromVector(it.subtract(body.player.eyePosition)) }
        ?: ViewRotation(bedYaw, 30f)
    body.look(targetRot, LookPurpose.AIM)
    val hit = sentHit(support, Direction.UP) ?: return
    if (abs(Mth.wrapDegrees(body.sentRotation.yRot - bedYaw)) >= 35f) return
    if (body.level.getBlockState(bedPos).canBeReplaced()) {
        navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        body.swing(InteractionHand.MAIN_HAND)
    }
}

private fun Agent.aimBedTarget(bedPos: BlockPos, hotbar: Int): BlockHitResult? {
    if (hotbar >= 0) body.selectHotbarSlot(hotbar)
    val point = seenPoint(bedPos, Direction.UP) ?: seenPoint(bedPos, null)
    if (point != null) body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.AIM)
    return sentHit(bedPos, Direction.UP) ?: sentHit(bedPos, null)
}

internal suspend fun Agent.placeDragonBlockInSight(slot: Int, pos: BlockPos): Boolean =
    placeDragonBlock(slot, pos, allowWalk = false)

internal suspend fun Agent.placeDragonBlockFast(slot: Int, pos: BlockPos): Boolean =
    placeDragonBlock(slot, pos, allowWalk = true)

private suspend fun Agent.placeDragonBlock(slot: Int, pos: BlockPos, allowWalk: Boolean): Boolean {
    val level = body.level
    if (!level.getBlockState(pos).canBeReplaced() || body.player.boundingBox.intersects(AABB(pos))) return false
    val supports = (listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL + Direction.UP)
        .filter { !level.getBlockState(pos.relative(it)).getCollisionShape(level, pos.relative(it)).isEmpty }
    fun seen() = supports.firstOrNull { seenPoint(pos.relative(it), it.opposite) != null }
    val support = seen()
        ?: (if (allowWalk) supports.firstOrNull { reach(pos.relative(it), it.opposite) }?.let { seen() } else null)
        ?: return false
    try {
        val hotbar = hold(slot)
        val hit = aimAt(pos.relative(support), support.opposite, hotbar) ?: return false
        body.selectHotbarSlot(hotbar)
        navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        body.swing(InteractionHand.MAIN_HAND)
        if (tickConditional(12) { takeMovement(); !level.getBlockState(pos).canBeReplaced() }) return false
        if (body.traits.exactSimulation) waitTicks(1)
        return !level.getBlockState(pos).canBeReplaced()
    } finally {
        body.releaseHotbarSlot()
    }
}

internal suspend fun Agent.placeDragonBedFast(bedSlot: Int, foot: BlockPos, facing: Direction): Boolean {
    val yaw = ViewRotation.fromVector(facing.unitVec3).yRot
    tickConditional(5) {
        takeMovement()
        body.look(ViewRotation(yaw, body.player.xRot), LookPurpose.AIM)
        abs(Mth.wrapDegrees(body.sentRotation.yRot - yaw)) < 20f
    }
    return placeDragonBlockFast(bedSlot, foot)
}

internal fun Agent.findDragon(): EnderDragon? {
    val pos = body.player.position()
    val box = AABB(
        pos.x - DRAGON_SCAN_RANGE, -64.0, pos.z - DRAGON_SCAN_RANGE,
        pos.x + DRAGON_SCAN_RANGE, 256.0, pos.z + DRAGON_SCAN_RANGE,
    )
    return body.level.getEntitiesOfClass(EnderDragon::class.java, box) { it.isAlive }.firstOrNull()
}

internal fun Agent.shieldBlockSlot(): Int? {
    val inventory = body.player.inventory
    val obsidian = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inventory.getItem(it).`is`(Items.OBSIDIAN) }
    return obsidian ?: (0 until Inventory.INVENTORY_SIZE).firstOrNull { isBuildingBlock(inventory.getItem(it)) }
}

internal fun Agent.bedSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(ItemTags.BEDS) }
