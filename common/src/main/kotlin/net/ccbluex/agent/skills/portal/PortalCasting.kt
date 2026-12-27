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
import net.ccbluex.agent.skills.gather.fillFluid
import net.ccbluex.agent.skills.gather.meetsFluidSource
import net.ccbluex.agent.skills.gather.scoopFluidAt
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

private const val MOLD_BLOCKS_NEEDED = 18
private const val DRAIN_WAIT_TICKS = 40

/**
 * Finds an existing portal frame to repair or a lava pool site within [radius], builds all ten obsidian frame blocks
 * using carried obsidian or a single-bucket water-curtain cast, and lights it when flint and steel or a fire charge
 * is carried.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.castAndLightNetherPortal(radius: Int = 24): PortalResult {
    val center = body.player.blockPosition()
    val site = PortalFrames.findExisting(body.level, center, radius)
        ?: PortalFrames.findLavaPoolSite(body.level, center, radius)
        ?: return PortalResult.Failed("no portal frame or lava pool within $radius blocks")
    return buildAndLightPortal(site, radius)
}

/**
 * Completes the 4 by 5 obsidian frame at [site] using carried obsidian first and single-bucket water-curtain lava
 * casting for any remaining slots, then lights it when an igniter is carried.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.buildAndLightPortal(site: PortalSite, lavaRadius: Int = 24): PortalResult {
    if (site.isLit(body.level)) return PortalResult.Lit(site)
    val built = buildNetherPortal(site, lavaRadius)
    if (built is PortalResult.Failed) return built
    return if (lightNetherPortal(site)) PortalResult.Lit(site) else PortalResult.Built(site)
}

/**
 * Builds all missing obsidian frame blocks of [site]. Places carried obsidian first; casts remaining slots from lava
 * sources within [lavaRadius] using a water curtain behind the frame so one bucket suffices and the lava pool stays
 * intact.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.buildNetherPortal(site: PortalSite, lavaRadius: Int = 24): PortalResult {
    if (site.isFrameComplete(body.level)) return PortalResult.Built(site)
    placeCarriedObsidian(site)
    if (site.isFrameComplete(body.level)) return PortalResult.Built(site)
    val error = validateCastSupplies()
        ?: prepareCastMold(site)
        ?: castHalf(site, left = true, lavaRadius = lavaRadius)?.let { "left half: $it" }
        ?: castHalf(site, left = false, lavaRadius = lavaRadius)?.let { "right half: $it" }
    return when {
        error != null -> PortalResult.Failed(error)
        site.isFrameComplete(body.level) -> PortalResult.Built(site)
        else -> PortalResult.Failed("portal frame incomplete after cast")
    }
}

/**
 * Clears stray blocks inside [site]'s 2 by 3 opening and ignites it with flint and steel or a fire charge.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.lightNetherPortal(site: PortalSite): Boolean {
    val level = body.level
    if (site.isLit(level)) return true
    if (!site.isFrameComplete(level)) return false
    tickConditional(DRAIN_WAIT_TICKS) {
        site.interior.all { level.getFluidState(it).isEmpty }
    }
    for (cell in site.interior) {
        val state = level.getBlockState(cell)
        if (!state.isAir && !state.`is`(Blocks.NETHER_PORTAL) && !dig(cell, forDrops = false)) return false
    }
    val igniter = slotOfItem(Items.FLINT_AND_STEEL) ?: slotOfItem(Items.FIRE_CHARGE) ?: return false
    val floor = site.bottom.first()
    return useItemOn(igniter, floor, Direction.UP) { site.isLit(level) }
}

/**
 * Walks into an active nether portal at [portalPos] (or the nearest lit portal within 24 blocks) and waits until the
 * level dimension changes or [timeoutTicks] elapses.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.enterNetherPortal(portalPos: BlockPos? = null, timeoutTicks: Int = 200): Boolean {
    val startDimension = body.level.dimension()
    val target = portalPos ?: PortalFrames.findLitPortal(body.level, body.player.blockPosition()) ?: return false
    if (goTo(Vec3.atBottomCenterOf(target), 0.4) != Ending.ARRIVED) return false
    val timedOut = tickConditional(timeoutTicks) {
        takeMovement()
        !body.player.isAlive || body.level.dimension() != startDimension
    }
    return !timedOut && body.level.dimension() != startDimension
}

private suspend fun Agent.placeCarriedObsidian(site: PortalSite) {
    for (cell in site.missingFrame(body.level)) {
        val slot = slotOfItem(Items.OBSIDIAN) ?: return
        val state = body.level.getBlockState(cell)
        if (!state.canBeReplaced() && !dig(cell, forDrops = false)) continue
        placeBlock(slot, cell)
    }
}

private suspend fun Agent.validateCastSupplies(): String? {
    val inventory = body.player.inventory
    if (inventory.countItem(Items.WATER_BUCKET) == 0) {
        if (inventory.countItem(Items.BUCKET) == 0 || fillFluid(Blocks.WATER, Items.WATER_BUCKET) != true) {
            return "water bucket required for lava-pool portal casting"
        }
    }
    val blocks = (0 until Inventory.INVENTORY_SIZE).sumOf { slot ->
        val stack = inventory.getItem(slot)
        if (isBuildingBlock(stack)) stack.count else 0
    }
    return if (blocks < MOLD_BLOCKS_NEEDED) "need at least $MOLD_BLOCKS_NEEDED building blocks for cast mold" else null
}

private suspend fun Agent.prepareCastMold(site: PortalSite): String? =
    placeLowerMold(site)
        ?: placeMidMold(site)
        ?: placeTopStep(site)
        ?: placeUpperMold(site)

private suspend fun Agent.placeLowerMold(site: PortalSite): String? {
    for (pos in site.lowerMold) {
        if (!body.level.getBlockState(pos).canBeReplaced()) continue
        if (pos == site.at(1, 2, 3) || pos == site.at(1, 2, 2)) {
            goTo(Vec3.atBottomCenterOf(site.at(2, 1, 2)), 0.4)
        }
        if (!placeMoldBlock(site, pos)) return "could not place lower mold block at $pos"
    }
    return null
}

private suspend fun Agent.placeMidMold(site: PortalSite): String? {
    if (site.midMold.none { body.level.getBlockState(it).canBeReplaced() }) return null
    goTo(Vec3.atBottomCenterOf(site.step1Pos), 0.6)
    goTo(Vec3.atBottomCenterOf(site.step2Pos), 0.6)
    goTo(Vec3.atBottomCenterOf(site.topStepBlock), 0.5)
    for (pos in site.midMold) {
        if (!body.level.getBlockState(pos).canBeReplaced()) continue
        if (!placeMoldBlock(site, pos)) return "could not place mid mold block at $pos"
    }
    return null
}

private suspend fun Agent.placeTopStep(site: PortalSite): String? {
    if (!body.level.getBlockState(site.topStepBlock).canBeReplaced()) return null
    goTo(Vec3.atBottomCenterOf(site.step1Pos), 0.5)
    goTo(Vec3.atBottomCenterOf(site.step2Pos), 0.4)
    return if (placeMoldBlock(site, site.topStepBlock)) null else "could not place top step at ${site.topStepBlock}"
}

private suspend fun Agent.placeUpperMold(site: PortalSite): String? {
    if (!climbToHighStand(site)) return "could not climb onto cast stair at ${site.highStandPos}"
    for (pos in site.upperMold) {
        if (!body.level.getBlockState(pos).canBeReplaced()) continue
        if (!placeMoldBlock(site, pos)) return "could not place upper mold block at $pos"
    }
    return null
}

private suspend fun Agent.climbToHighStand(site: PortalSite): Boolean {
    if (body.player.blockPosition() == site.highStandPos) return true
    goTo(Vec3.atBottomCenterOf(site.step1Pos), 0.6)
    goTo(Vec3.atBottomCenterOf(site.step2Pos), 0.6)
    return goTo(Vec3.atBottomCenterOf(site.highStandPos), 0.6) == Ending.ARRIVED
}

private suspend fun Agent.placeMoldBlock(site: PortalSite, pos: BlockPos): Boolean {
    val slot = buildingSlot() ?: return false
    if (body.player.boundingBox.intersects(AABB(pos))) {
        val aside = if (pos.y > site.origin.y + 1) site.at(2, 1, 2) else site.at(2, 1, 1)
        goTo(Vec3.atBottomCenterOf(aside), 0.4)
    }
    return placeBlock(slot, pos)
}

private suspend fun Agent.castHalf(site: PortalSite, left: Boolean, lavaRadius: Int): String? {
    val cells = halfCells(site, left)
    if (cells.all { body.level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) return null
    prepareHalfFloor(site, left)?.let { return it }
    val waterPos = if (left) site.leftWater else site.rightWater
    val waterWall = if (left) site.leftWaterWall else site.rightWaterWall
    if (!climbToHighStand(site)) return "could not reach highStandPos ${site.highStandPos}"
    val poured = pourBucket(Items.WATER_BUCKET, waterWall, site.front) {
        body.level.getFluidState(waterPos).type == Fluid.WATER
    }
    if (!poured) return "could not pour water at $waterPos"
    return try {
        castHalfCells(site, left, cells, lavaRadius)
    } finally {
        recoverWater(site, waterPos)
    }
}

private fun halfCells(site: PortalSite, left: Boolean): List<BlockPos> = if (left) {
    listOf(site.at(1, 0), site.at(0, 1), site.at(0, 2), site.at(0, 3), site.at(1, 4))
} else {
    listOf(site.at(2, 0), site.at(3, 1), site.at(3, 2), site.at(3, 3), site.at(2, 4))
}

private suspend fun Agent.prepareHalfFloor(site: PortalSite, left: Boolean): String? {
    val drain = if (left) site.leftDrain else site.rightDrain
    val bottom = if (left) site.at(1, 0) else site.at(2, 0)
    if (!body.level.getBlockState(drain).isAir && !dig(drain, forDrops = false)) {
        return "could not dig drain $drain"
    }
    val bottomState = body.level.getBlockState(bottom)
    if (!bottomState.`is`(Blocks.OBSIDIAN) && !bottomState.isAir && !dig(bottom, forDrops = false)) {
        return "could not dig bottom $bottom"
    }
    return null
}

private suspend fun Agent.castHalfCells(
    site: PortalSite,
    left: Boolean,
    cells: List<BlockPos>,
    lavaRadius: Int,
): String? {
    val reserved = site.frame.toSet()
    val curtainCol = if (left) 1 else 2
    tickConditional(30) {
        body.level.getFluidState(site.at(curtainCol, 1)).type == Fluid.WATER
    }
    for (cell in cells) {
        if (body.level.getBlockState(cell).`is`(Blocks.OBSIDIAN)) continue
        if (left && cell == site.at(1, 4)) {
            climbToHighStand(site)
            if (body.level.getBlockState(site.topLeftCorner).canBeReplaced() &&
                !placeMoldBlock(site, site.topLeftCorner)
            ) {
                return "could not place topLeftCorner ${site.topLeftCorner}"
            }
        }
        val err = castObsidianCell(site, cell, reserved, lavaRadius)
        if (err != null) return err
    }
    return null
}

private suspend fun Agent.castObsidianCell(
    site: PortalSite,
    cell: BlockPos,
    reserved: Set<BlockPos>,
    lavaRadius: Int,
): String? {
    if (!ensureLavaBucket(site, reserved, lavaRadius)) return "could not scoop lava for $cell"
    if (cell.y >= site.origin.y + 3) {
        if (!climbToHighStand(site)) return "could not reach highStandPos for $cell"
        if (cell == site.at(2, 4)) goTo(Vec3.atBottomCenterOf(site.highStandRightPos), 0.5)
    } else if (goTo(Vec3.atBottomCenterOf(site.standPos), 1.0) != Ending.ARRIVED) {
        return "could not reach standPos ${site.standPos} for $cell"
    }
    val (against, face) = castClickFace(site, cell) ?: return "no solid click face for $cell"
    val ok = pourBucket(Items.LAVA_BUCKET, against, face) {
        body.level.getBlockState(cell).`is`(Blocks.OBSIDIAN)
    }
    return if (ok) null else "could not cast obsidian at $cell via $against/$face"
}

private fun Agent.castClickFace(site: PortalSite, cell: BlockPos): Pair<BlockPos, Direction>? {
    val level = body.level
    val preferred = listOf(
        site.front.opposite,
        Direction.DOWN,
        site.right.opposite,
        site.right,
        site.front,
        Direction.UP,
    )
    val candidates = preferred.mapNotNull { offset ->
        val against = cell.relative(offset)
        val state = level.getBlockState(against)
        if (!state.getCollisionShape(level, against).isEmpty) against to offset.opposite else null
    }
    return candidates.firstOrNull { (against, face) -> seenPoint(against, face) != null }
        ?: candidates.firstOrNull()
}

private suspend fun Agent.ensureLavaBucket(
    site: PortalSite,
    reserved: Set<BlockPos>,
    lavaRadius: Int,
): Boolean {
    if (slotOfItem(Items.LAVA_BUCKET) != null) return true
    val bucket = slotOfItem(Items.BUCKET) ?: return false
    if (body.player.blockY > site.origin.y + 1) {
        goTo(Vec3.atBottomCenterOf(site.standPos), 1.0)
    }
    val candidates = PortalFrames.lavaSources(body.level, site.standPos, lavaRadius, 8)
        .filter { it !in reserved }
        .take(6)
    return candidates.any { source -> scoopFluidAt(bucket, source, Items.LAVA_BUCKET) }
}

private suspend fun Agent.pourBucket(
    bucketItem: Item,
    against: BlockPos,
    face: Direction,
    done: () -> Boolean,
): Boolean {
    val slot = slotOfItem(bucketItem) ?: return false
    if (!reach(against, face)) return false
    try {
        val hotbar = hold(slot)
        if (aimAt(against, face, hotbar) == null) return false
        body.selectHotbarSlot(hotbar)
        body.useItem(InteractionHand.MAIN_HAND)
        body.swing(InteractionHand.MAIN_HAND)
        tickConditional(20) {
            takeMovement()
            done()
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return done()
}

private suspend fun Agent.recoverWater(site: PortalSite, waterPos: BlockPos) {
    if (body.level.getFluidState(waterPos).type != Fluid.WATER) return
    val bucket = slotOfItem(Items.BUCKET) ?: return
    val point = Vec3.atCenterOf(waterPos)
    climbToHighStand(site)
    try {
        val hotbar = hold(bucket)
        tickUntil { ticks ->
            if (!body.player.isAlive) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.AIM)
            if (ticks % 4 == 0 && meetsFluidSource(waterPos)) body.useItem(InteractionHand.MAIN_HAND)
            body.player.inventory.countItem(Items.WATER_BUCKET) > 0 || ticks >= 40
        }
    } finally {
        body.releaseHotbarSlot()
    }
}

private fun Agent.slotOfItem(item: Item): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(item) }

private fun Agent.buildingSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { isBuildingBlock(body.player.inventory.getItem(it)) }
