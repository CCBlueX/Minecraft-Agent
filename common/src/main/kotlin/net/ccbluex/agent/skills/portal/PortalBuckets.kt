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

package net.ccbluex.agent.skills.portal

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.canSeeFluidFromHere
import net.ccbluex.agent.skills.gather.fillFluid
import net.ccbluex.agent.skills.gather.meetsFluidSource
import net.ccbluex.agent.skills.gather.scoopFluidAt
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * Places any carried obsidian into missing frame cells of [site], using a compact 2-block step and top corner anchor
 * when carrying enough obsidian to finish the frame without lava casting.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.placeCarriedObsidian(site: PortalSite) {
    val missing = site.missingFrame(body.level)
    if (missing.isEmpty()) return
    val fullObsidian = body.player.inventory.countItem(Items.OBSIDIAN) >= missing.size
    for (cell in missing.filter { it.y <= site.origin.y + 2 }) {
        val slot = slotOfItem(Items.OBSIDIAN) ?: return
        val state = body.level.getBlockState(cell)
        if (!state.canBeReplaced() && !dig(cell, forDrops = false)) continue
        placeBlock(slot, cell)
    }
    val upper = site.missingFrame(body.level).filter { it.y >= site.origin.y + 3 }
    if (upper.isEmpty() || slotOfItem(Items.OBSIDIAN) == null) return
    if (!fullObsidian) {
        for (cell in upper) {
            val slot = slotOfItem(Items.OBSIDIAN) ?: return
            if (body.level.getBlockState(cell).canBeReplaced()) placeBlock(slot, cell)
        }
        return
    }
    placeUpperObsidianWithStep(site)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeUpperObsidianWithStep(site: PortalSite) {
    val stepBlocks = listOf(site.at(3, 1, 1), site.at(3, 2, 1), site.at(2, 1, 1))
    goTo(Vec3.atBottomCenterOf(site.at(0, 1, 1)), 0.55)
    for (pos in stepBlocks) {
        if (!body.level.getBlockState(pos).canBeReplaced()) continue
        if (body.player.boundingBox.intersects(AABB(pos))) goTo(Vec3.atBottomCenterOf(site.at(0, 1, 1)), 0.45)
        val slot = buildingSlot() ?: break
        placeBlock(slot, pos)
    }
    goTo(Vec3.atBottomCenterOf(site.at(2, 2, 1)), 0.55)
    goTo(Vec3.atBottomCenterOf(site.at(3, 3, 1)), 0.55)
    placeObsidianCells(listOf(site.at(0, 3, 0), site.at(3, 3, 0)))
    if (site.topBar.any { !body.level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) {
        placeTopBarObsidian(site)
    }
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeTopBarObsidian(site: PortalSite) {
    val leftCorner = site.at(0, 4, 0)
    val hasLeftCorner = !body.level.getBlockState(leftCorner).canBeReplaced() ||
        (buildingSlot()?.let { placeBlock(it, leftCorner) } == true)
    val orderedTop = if (hasLeftCorner) {
        listOf(site.at(1, 4, 0), site.at(2, 4, 0))
    } else {
        val rightCorner = site.at(3, 4, 0)
        if (body.level.getBlockState(rightCorner).canBeReplaced()) buildingSlot()?.let { placeBlock(it, rightCorner) }
        listOf(site.at(2, 4, 0), site.at(1, 4, 0))
    }
    placeObsidianCells(orderedTop)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeObsidianCells(cells: List<BlockPos>) {
    for (cell in cells) {
        val slot = slotOfItem(Items.OBSIDIAN) ?: return
        if (body.level.getBlockState(cell).canBeReplaced()) placeBlock(slot, cell)
    }
}

/**
 * Ensures a water bucket is carried (filling an empty bucket from nearby water if needed); returns an error message
 * when none is available.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.validateWaterBucket(): String? {
    val inventory = body.player.inventory
    if (inventory.countItem(Items.WATER_BUCKET) == 0) {
        if (inventory.countItem(Items.BUCKET) == 0 || fillFluid(Blocks.WATER, Items.WATER_BUCKET) != true) {
            return "water bucket required for lava-pool portal casting"
        }
    }
    return null
}

/**
 * Pours [bucketItem] against [against]'s [face] until [done] holds.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.pourBucket(
    bucketItem: Item,
    against: BlockPos,
    face: Direction,
    done: () -> Boolean,
): Boolean {
    val slot = slotOfItem(bucketItem) ?: return false
    if (!reach(against, face)) return false
    try {
        val hotbar = hold(slot)
        repeat(2) {
            aimAt(against, face, hotbar) ?: return@repeat
            body.selectHotbarSlot(hotbar)
            body.useItem(InteractionHand.MAIN_HAND)
            body.swing(InteractionHand.MAIN_HAND)
            val timedOut = tickConditional(12) {
                takeMovement()
                body.selectHotbarSlot(hotbar)
                done()
            }
            if (!timedOut) return true
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return done()
}

/**
 * Scoops the water source at [waterPos] back into an empty bucket without climbing.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.recoverWaterInPlace(waterPos: BlockPos) {
    if (body.level.getFluidState(waterPos).type != Fluid.WATER) return
    val bucket = slotOfItem(Items.BUCKET) ?: return
    val point = Vec3.atCenterOf(waterPos)
    if (body.player.eyePosition.distanceTo(point) > 4.0) {
        goTo(point, 3.2)
    }
    try {
        val hotbar = hold(bucket)
        tickUntil { ticks ->
            if (!body.player.isAlive) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.AIM)
            if (ticks % 2 == 0 && meetsFluidSource(waterPos)) body.useItem(InteractionHand.MAIN_HAND)
            body.player.inventory.countItem(Items.WATER_BUCKET) > 0 || ticks >= 30
        }
    } finally {
        body.releaseHotbarSlot()
    }
}

/**
 * Inventory slot holding [item], or null when absent.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.slotOfItem(item: Item): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(item) }

/**
 * Inventory slot holding a building block, or null when absent.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.buildingSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { slot ->
        val stack = body.player.inventory.getItem(slot)
        !stack.`is`(Items.OBSIDIAN) && isBuildingBlock(stack)
    }

/**
 * Total count of carried building blocks.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.countBuildingBlocks(): Int {
    val inventory = body.player.inventory
    return (0 until Inventory.INVENTORY_SIZE).sumOf { slot ->
        val stack = inventory.getItem(slot)
        if (!stack.`is`(Items.OBSIDIAN) && isBuildingBlock(stack)) stack.count else 0
    }
}

/**
 * Whether [pos] is air or replaceable with no fluid in [level].
 *
 * @agent gemini-4-neon
 */
internal fun isClearPortalCell(level: BlockGetter, pos: BlockPos): Boolean {
    val state = level.getBlockState(pos)
    return (state.isAir || state.canBeReplaced()) && state.fluidState.isEmpty
}

/**
 * Whether [pos] has a dry sturdy top face in [level].
 *
 * @agent gemini-4-neon
 */
internal fun isDrySturdyFloor(level: BlockGetter, pos: BlockPos): Boolean =
    level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP) && level.getFluidState(pos).isEmpty

/**
 * Nearest dry shore standing position to [near] with direct line of sight to fluid [source].
 *
 * @agent gemini-4-neon
 */
internal fun Agent.findDryShoreFor(source: BlockPos, near: BlockPos): BlockPos? {
    val target = Vec3(source.x + 0.5, source.y + 0.7, source.z + 0.5)
    var best: BlockPos? = null
    var bestDist = Double.MAX_VALUE
    for (dx in -3..3) {
        for (dz in -3..3) {
            val stand = BlockPos(source.x + dx, source.y + 1, source.z + dz)
            if (!isDryShoreStand(stand, source, target)) continue
            val d = stand.distSqr(near)
            if (d < bestDist) {
                bestDist = d
                best = stand
            }
        }
    }
    return best
}

private fun Agent.isDryShoreStand(stand: BlockPos, source: BlockPos, target: Vec3): Boolean {
    val level = body.level
    if (!isDrySturdyFloor(level, stand.below())) return false
    if (!isClearPortalCell(level, stand) || !isClearPortalCell(level, stand.above())) return false
    val eye = Vec3(stand.x + 0.5, stand.y + 1.62, stand.z + 0.5)
    if (eye.distanceTo(target) > 4.2) return false
    val clip = ClipContext(eye, target, ClipContext.Block.OUTLINE, body.player, ClipContext.Fluid.SOURCE_ONLY)
    val hit = level.clip(clip)
    return hit.type == HitResult.Type.BLOCK && hit.blockPos == source
}

/**
 * Whether fluid [source] is visible from the player's eye position when standing on [stand].
 *
 * @agent gemini-4-neon
 */
internal fun Agent.canSeeFluidFrom(stand: BlockPos, source: BlockPos): Boolean {
    val eye = Vec3(stand.x + 0.5, stand.y + 1.62, stand.z + 0.5)
    val target = Vec3(source.x + 0.5, source.y + 0.7, source.z + 0.5)
    if (eye.distanceTo(target) > body.player.blockInteractionRange() - 0.15) return false
    val clip = ClipContext(eye, target, ClipContext.Block.OUTLINE, body.player, ClipContext.Fluid.SOURCE_ONLY)
    val hit = body.level.clip(clip)
    return hit.type == HitResult.Type.BLOCK && hit.blockPos == source
}

/**
 * Ensures the agent carries a filled lava bucket for an inline portal cast, preferring lava sources visible from the
 * current perch, then from step 1, then from the nearest dry shore spot.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.ensureInlineLava(site: PortalSite, reserved: Set<BlockPos>, lavaRadius: Int): Boolean {
    if (slotOfItem(Items.LAVA_BUCKET) != null) return true
    val bucket = slotOfItem(Items.BUCKET) ?: return false
    val level = body.level
    val playerPos = body.player.blockPosition()
    val sources = PortalFrames.lavaSources(level, site.standPos, lavaRadius, 8)
        .filter { it !in reserved && level.getBlockState(it.above()).isAir }
    return scoopInSightOrStep1(site, bucket, sources, playerPos) || scoopFromDryShore(bucket, sources, playerPos)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.scoopInSightOrStep1(
    site: PortalSite,
    bucket: Int,
    sources: List<BlockPos>,
    playerPos: BlockPos,
): Boolean {
    val inSight = sources.filter { canSeeFluidFromHere(it) }.minByOrNull { it.distSqr(playerPos) }
    if (inSight != null && scoopFluidAt(bucket, inSight, Items.LAVA_BUCKET)) return true
    val step1 = site.at(2, 2, 1)
    if (playerPos == step1) return false
    val fromStep1 = sources.filter { canSeeFluidFrom(step1, it) }.minByOrNull { it.distSqr(step1) } ?: return false
    return stepToInlinePerch(site, high = false) && scoopFluidAt(bucket, fromStep1, Items.LAVA_BUCKET)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.scoopFromDryShore(bucket: Int, sources: List<BlockPos>, playerPos: BlockPos): Boolean {
    val shoreTargets = sources.asSequence()
        .mapNotNull { source -> findDryShoreFor(source, playerPos)?.let { shore -> source to shore } }
        .sortedBy { (_, shore) -> shore.distSqr(playerPos) }
        .take(6)
        .toList()
    for ((source, shore) in shoreTargets) {
        if (goTo(Vec3.atBottomCenterOf(shore), 0.55) == Ending.ARRIVED &&
            scoopFluidAt(bucket, source, Items.LAVA_BUCKET)
        ) {
            return true
        }
    }
    return sources.asSequence()
        .sortedBy { it.distSqr(playerPos) }
        .take(4)
        .any { scoopFluidAt(bucket, it, Items.LAVA_BUCKET) }
}

/**
 * Steps cleanly onto the 1-block (`high = false`) or 2-block (`high = true`) inline casting perch of [site].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.stepToInlinePerch(site: PortalSite, high: Boolean): Boolean {
    val step1 = site.at(2, 2, 1)
    val step2 = site.at(3, 3, 1)
    val target = if (high) step2 else step1
    if (body.player.blockPosition() == target) return true
    if (body.player.blockPosition().distSqr(site.at(0, 1, 1)) <= 2.0) {
        goTo(Vec3.atBottomCenterOf(site.at(2, 1, 2)), 0.55)
    }
    goTo(Vec3.atBottomCenterOf(target), 0.45)
    if (body.player.blockY >= target.y && body.player.blockPosition().distSqr(target) <= 1.0) return true
    if (high && body.player.blockPosition() != step1) {
        goTo(Vec3.atBottomCenterOf(step1), 0.45)
        goTo(Vec3.atBottomCenterOf(step2), 0.45)
    }
    return body.player.blockY >= target.y && body.player.blockPosition().distSqr(target) <= 1.0
}
