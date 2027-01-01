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
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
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
 * Fast block placement for portal molds and obsidian frames without multi-tick post-place idle delays.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.placePortalBlock(slot: Int, pos: BlockPos, allowWalk: Boolean = true): Boolean {
    val level = body.level
    if (!level.getBlockState(pos).canBeReplaced() || body.player.boundingBox.intersects(AABB(pos))) return false
    val supports = (listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL + Direction.UP)
        .filter { !level.getBlockState(pos.relative(it)).getCollisionShape(level, pos.relative(it)).isEmpty }
    fun seen() = supports.firstOrNull { seenPoint(pos.relative(it), it.opposite) != null }
    val support = seen()
        ?: (if (allowWalk) supports.firstOrNull { reach(pos.relative(it), it.opposite) }?.let { seen() } else null)
        ?: return false
    val against = pos.relative(support)
    val face = support.opposite
    try {
        val hotbar = hold(slot)
        val hit = aimAt(against, face, hotbar) ?: return false
        body.selectHotbarSlot(hotbar)
        navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        body.swing(InteractionHand.MAIN_HAND)
        if (level.getBlockState(pos).canBeReplaced() &&
            tickConditional(15) { takeMovement(); !level.getBlockState(pos).canBeReplaced() }
        ) {
            return false
        }
        repeat(body.latencyMillis / 25) { takeMovement(); waitTicks(1) }
        return !level.getBlockState(pos).canBeReplaced()
    } finally {
        body.releaseHotbarSlot()
    }
}

/**
 * Places any carried obsidian into missing frame cells of [site], using a compact 2-block step and top corner anchor
 * when carrying enough obsidian to finish the frame without lava casting.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.placeCarriedObsidian(site: PortalSite) {
    val missing = site.missingFrame(body.level)
    if (missing.isEmpty() || slotOfItem(Items.OBSIDIAN) == null) return
    val fullObsidian = body.player.inventory.countItem(Items.OBSIDIAN) >= missing.size
    val surface = body.level.getBlockState(site.at(0, 0, 1)).canBeReplaced()
    val groundMaxY = site.origin.y + if (surface) 1 else 2
    for (corner in listOf(site.at(0, 0, 0), site.at(3, 0, 0))) {
        if (body.level.getBlockState(corner).canBeReplaced()) buildingSlot()?.let { placePortalBlock(it, corner) }
    }
    for (cell in missing.filter { it.y <= groundMaxY }) {
        val slot = slotOfItem(Items.OBSIDIAN) ?: return
        val state = body.level.getBlockState(cell)
        if (!state.canBeReplaced() && !dig(cell, forDrops = false)) continue
        placePortalBlock(slot, cell)
    }
    val upper = site.missingFrame(body.level).filter { it.y > groundMaxY }
    if (upper.isEmpty() || slotOfItem(Items.OBSIDIAN) == null) return
    if (!fullObsidian) {
        placeObsidianCells(upper)
        return
    }
    placeUpperObsidianWithStep(site, surface)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeUpperObsidianWithStep(site: PortalSite, surface: Boolean) {
    val stepStand = site.at(0, if (surface) 0 else 1, 1)
    goTo(Vec3.atBottomCenterOf(stepStand), 0.55)
    val steps = if (surface) {
        listOf(site.at(3, 0, 1), site.at(3, 1, 1), site.at(2, 0, 1), site.at(2, 1, 1), site.at(1, 0, 1))
    } else {
        listOf(site.at(3, 1, 1), site.at(3, 2, 1), site.at(2, 1, 1))
    }
    for (pos in steps) {
        if (!body.level.getBlockState(pos).canBeReplaced()) continue
        if (body.player.boundingBox.intersects(AABB(pos))) goTo(Vec3.atBottomCenterOf(stepStand), 0.45)
        placePortalBlock(buildingSlot() ?: break, pos)
    }
    if (surface) {
        goTo(Vec3.atBottomCenterOf(site.at(1, 1, 1)), 0.55)
        placeObsidianCells(listOf(site.at(0, 2, 0), site.at(3, 2, 0)))
        if (body.level.getBlockState(site.at(3, 2, 1)).canBeReplaced()) {
            buildingSlot()?.let { placePortalBlock(it, site.at(3, 2, 1)) }
        }
    }
    goTo(Vec3.atBottomCenterOf(site.at(2, 2, 1)), 0.55)
    goTo(Vec3.atBottomCenterOf(site.at(3, 3, 1)), 0.55)
    placeObsidianCells(listOf(site.at(0, 3, 0), site.at(3, 3, 0)))
    if (site.topBar.any { !body.level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) placeTopBarObsidian(site)
    placeObsidianCells(site.missingFrame(body.level))
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeTopBarObsidian(site: PortalSite) {
    val leftCorner = site.at(0, 4, 0)
    val hasLeft = !body.level.getBlockState(leftCorner).canBeReplaced() ||
        buildingSlot()?.let { placePortalBlock(it, leftCorner) } == true
    val orderedTop = if (hasLeft) {
        listOf(site.at(1, 4, 0), site.at(2, 4, 0))
    } else {
        val right = site.at(3, 4, 0)
        if (body.level.getBlockState(right).canBeReplaced()) buildingSlot()?.let { placePortalBlock(it, right) }
        listOf(site.at(2, 4, 0), site.at(1, 4, 0))
    }
    placeObsidianCells(orderedTop)
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.placeObsidianCells(cells: List<BlockPos>) {
    for (cell in cells) {
        val slot = slotOfItem(Items.OBSIDIAN) ?: return
        if (body.level.getBlockState(cell).canBeReplaced()) placePortalBlock(slot, cell)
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
    if (inventory.countItem(Items.WATER_BUCKET) > 0) return null
    val filled = inventory.countItem(Items.BUCKET) > 0 && fillFluid(Blocks.WATER, Items.WATER_BUCKET) == true
    return if (filled) null else "water bucket required for lava-pool portal casting"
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
            if (done() || !tickConditional(10) { takeMovement(); body.selectHotbarSlot(hotbar); done() }) return true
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
    if (body.player.eyePosition.distanceTo(point) > 4.0) goTo(point, 3.2)
    try {
        val hotbar = hold(bucket)
        var lastUse = -2
        tickUntil { ticks ->
            if (!body.player.isAlive) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.AIM)
            if (ticks - lastUse >= 2 && meetsFluidSource(waterPos)) {
                body.useItem(InteractionHand.MAIN_HAND)
                lastUse = ticks
            }
            body.player.inventory.countItem(Items.WATER_BUCKET) > 0 || ticks >= 28
        }
    } finally {
        body.releaseHotbarSlot()
    }
}

internal fun Agent.slotOfItem(item: Item): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(item) }

internal fun Agent.buildingSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { slot ->
        val stack = body.player.inventory.getItem(slot)
        !stack.`is`(Items.OBSIDIAN) && isBuildingBlock(stack)
    }

internal fun Agent.countBuildingBlocks(): Int = (0 until Inventory.INVENTORY_SIZE).sumOf { slot ->
    val stack = body.player.inventory.getItem(slot)
    if (!stack.`is`(Items.OBSIDIAN) && isBuildingBlock(stack)) stack.count else 0
}

internal fun isClearPortalCell(level: BlockGetter, pos: BlockPos): Boolean =
    level.getBlockState(pos).let { (it.isAir || it.canBeReplaced()) && it.fluidState.isEmpty }

internal fun isDrySturdyFloor(level: BlockGetter, pos: BlockPos): Boolean =
    level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP) && level.getFluidState(pos).isEmpty

internal fun Agent.findDryShoreFor(
    source: BlockPos,
    near: BlockPos,
    biasTarget: BlockPos = near,
    excluded: Set<BlockPos> = emptySet(),
): BlockPos? {
    val target = Vec3(source.x + 0.5, source.y + 0.7, source.z + 0.5)
    return (-3..3).flatMap { dx -> (-3..3).map { dz -> BlockPos(source.x + dx, source.y + 1, source.z + dz) } }
        .filter { it !in excluded && isDryShoreStand(it, source, target) }
        .minByOrNull { it.distSqr(near) + it.distSqr(biasTarget) * 0.65 }
}

private fun Agent.isDryShoreStand(stand: BlockPos, source: BlockPos, target: Vec3): Boolean {
    val level = body.level
    val clear = isDrySturdyFloor(level, stand.below()) &&
        isClearPortalCell(level, stand) &&
        isClearPortalCell(level, stand.above())
    if (!clear) return false
    val openNeighbors = Direction.Plane.HORIZONTAL.count { dir ->
        val side = stand.relative(dir)
        isClearPortalCell(level, side) && isClearPortalCell(level, side.above())
    }
    val eye = Vec3(stand.x + 0.5, stand.y + 1.62, stand.z + 0.5)
    if (openNeighbors < 2 || eye.distanceTo(target) > 4.2) return false
    val clip = ClipContext(eye, target, ClipContext.Block.OUTLINE, body.player, ClipContext.Fluid.SOURCE_ONLY)
    val hit = level.clip(clip)
    return hit.type == HitResult.Type.BLOCK && hit.blockPos == source
}

internal fun Agent.canSeeFluidFrom(stand: BlockPos, source: BlockPos): Boolean {
    val eye = Vec3(stand.x + 0.5, stand.y + 1.62, stand.z + 0.5)
    val target = Vec3(source.x + 0.5, source.y + 0.7, source.z + 0.5)
    if (eye.distanceTo(target) > body.player.blockInteractionRange() - 0.15) return false
    val clip = ClipContext(eye, target, ClipContext.Block.OUTLINE, body.player, ClipContext.Fluid.SOURCE_ONLY)
    val hit = body.level.clip(clip)
    return hit.type == HitResult.Type.BLOCK && hit.blockPos == source
}

/**
 * Ensures a filled lava bucket for inline casting, favoring sources already visible from the current perch or from
 * shore spots closest to both the player and [targetCell].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.ensureInlineLava(
    site: PortalSite,
    reserved: Set<BlockPos>,
    lavaRadius: Int,
    targetCell: BlockPos = site.standPos,
): Boolean {
    if (slotOfItem(Items.LAVA_BUCKET) != null) return true
    val bucket = slotOfItem(Items.BUCKET) ?: return false
    val level = body.level
    val playerPos = body.player.blockPosition()
    val sources = PortalFrames.lavaSources(level, site.standPos, lavaRadius, 8)
        .filter { it !in reserved && level.getBlockState(it.above()).isAir }
    val excluded = site.interior.toSet() + site.frame + site.at(1, 1, 1)
    return scoopInSightOrStep1(site, bucket, sources, playerPos) || scoopFromDryShore(
        site = site, bucket = bucket, sources = sources, targetCell = targetCell, excluded = excluded,
    )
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
private suspend fun Agent.scoopFromDryShore(
    site: PortalSite,
    bucket: Int,
    sources: List<BlockPos>,
    targetCell: BlockPos,
    excluded: Set<BlockPos>,
): Boolean {
    val playerPos = body.player.blockPosition()
    val shoreTargets = sources.asSequence()
        .mapNotNull { source -> findDryShoreFor(source, playerPos, targetCell, excluded)?.let { source to it } }
        .sortedBy { (_, shore) -> shore.distSqr(playerPos) + shore.distSqr(targetCell) * 0.65 }
        .take(6)
        .toList()
    for ((source, shore) in shoreTargets) {
        stepOffInlinePerchSafely(site, shore)
        val scooped = goTo(Vec3.atBottomCenterOf(shore), 0.75) == Ending.ARRIVED &&
            scoopFluidAt(bucket, source, Items.LAVA_BUCKET)
        if (scooped) return true
    }
    return sources.asSequence().sortedBy { it.distSqr(playerPos) }.take(4)
        .any { scoopFluidAt(bucket, it, Items.LAVA_BUCKET) }
}

@OptIn(ExperimentalAgentApi::class)
private suspend fun Agent.stepOffInlinePerchSafely(site: PortalSite, destination: BlockPos) {
    val pos = body.player.blockPosition()
    val onPerch = pos == site.at(2, 2, 1) || pos == site.at(3, 3, 1)
    val safeExit = site.at(2, 1, 2)
    if (onPerch && destination.distSqr(pos) > 9.0 &&
        isDrySturdyFloor(body.level, safeExit.below()) && isClearPortalCell(body.level, safeExit)
    ) {
        goTo(Vec3.atBottomCenterOf(safeExit), 0.65)
    }
}

/**
 * Steps cleanly onto the 1-block (`high = false`) or 2-block (`high = true`) inline casting perch of [site].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.stepToInlinePerch(site: PortalSite, high: Boolean): Boolean {
    val step1 = site.at(2, 2, 1)
    val target = if (high) site.at(3, 3, 1) else step1
    if (body.player.blockPosition() == target) return true
    if (body.player.blockPosition().distSqr(site.at(0, 1, 1)) <= 2.0 ||
        body.player.blockPosition().distSqr(target) > 12.0
    ) {
        goTo(Vec3.atBottomCenterOf(site.at(2, 1, 2)), 0.65)
    }
    goTo(Vec3.atBottomCenterOf(target), 0.45)
    if (body.player.blockY >= target.y && body.player.blockPosition().distSqr(target) <= 1.0) return true
    if (high && body.player.blockPosition() != step1) {
        goTo(Vec3.atBottomCenterOf(step1), 0.45)
        goTo(Vec3.atBottomCenterOf(target), 0.45)
    }
    return body.player.blockY >= target.y && body.player.blockPosition().distSqr(target) <= 1.0
}
