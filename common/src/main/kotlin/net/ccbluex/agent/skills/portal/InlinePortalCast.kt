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
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.canSeeFluidFromHere
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Items

private const val INLINE_MOLD_BLOCKS = 19
private const val MIN_INLINE_LAVA = 10
private const val MIN_UPPER_LAVA = 8
private val INLINE_ORIENTATIONS = listOf(
    Direction.EAST to Direction.SOUTH,
    Direction.EAST to Direction.NORTH,
    Direction.SOUTH to Direction.EAST,
    Direction.SOUTH to Direction.WEST,
)

/**
 * Finds an inline portal site directly on the edge of a surface lava pool within [radius] of [center], where a single
 * compact top water curtain casts the bottom obsidian pair, both pillars, and top-right block in one pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun PortalFrames.findInlineLavaPoolSite(
    level: BlockGetter,
    center: BlockPos,
    radius: Int = 24,
    depth: Int = 8,
): PortalSite? {
    val lava = lavaSources(level, center, radius, depth)
    if (lava.size < MIN_INLINE_LAVA) return null
    val checked = HashSet<PortalSite>()
    var best: PortalSite? = null
    var bestScore = Double.MAX_VALUE
    for (source in lava) {
        for ((right, front) in INLINE_ORIENTATIONS) {
            val origin = source.relative(right.opposite, 1)
            val site = PortalSite(origin, right, front)
            if (!checked.add(site)) continue
            val score = scoreInlineSite(level, site, center, lava) ?: continue
            if (score < bestScore) {
                bestScore = score
                best = site
            }
        }
    }
    return best
}

/**
 * Casts all ten obsidian frame blocks of [site] directly at the lava pool edge using a streamlined 14-block L-mold:
 * seals the back edge, digs the drain and casts the bottom obsidian pair immediately so lava cannot flow into the
 * drain, pours compact top water curtains to form both pillars and the top bar while scooping lava from the nearest
 * adjacent pool edge, recovers the water bucket, and lights the portal when carrying an igniter.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.castInlineLavaPoolPortal(site: PortalSite, lavaRadius: Int = 24): PortalResult {
    if (site.isLit(body.level)) return PortalResult.Lit(site)
    placeCarriedObsidian(site)
    if (site.isFrameComplete(body.level)) {
        return if (lightNetherPortal(site)) PortalResult.Lit(site) else PortalResult.Built(site)
    }
    val error = validateInlineSupplies()
        ?: prepareInlineMoldAndSteps(site)
        ?: castPillarsAndRightTop(site, lavaRadius)
        ?: castFinalLeftTop(site, lavaRadius)
    if (error != null) return PortalResult.Failed(error)
    if (!site.isFrameComplete(body.level)) return PortalResult.Failed("inline portal frame incomplete after cast")
    return if (lightNetherPortal(site)) PortalResult.Lit(site) else PortalResult.Built(site)
}

private fun scoreInlineSite(
    level: BlockGetter,
    site: PortalSite,
    center: BlockPos,
    lava: List<BlockPos>,
): Double? {
    if (!isBottomEdgeReady(level, site)) return null
    if (!hasInlineShore(level, site) || !hasInlineAirspace(level, site)) return null
    val consumedByBase = buildSet {
        add(site.at(1, 0, 0))
        add(site.at(2, 0, 0))
        add(site.at(3, 0, 0))
        if (level.getBlockState(site.at(4, 0, 0)).`is`(Blocks.LAVA)) add(site.at(4, 0, 0))
    }
    val remaining = lava.count { it !in consumedByBase && it.distSqr(site.standPos) <= 144.0 }
    val missingUpper = (site.leftPillar + site.rightPillar + site.topBar)
        .count { !level.getBlockState(it).`is`(Blocks.OBSIDIAN) }
    if (remaining < minOf(missingUpper, MIN_UPPER_LAVA)) return null
    return site.standPos.distSqr(center) * 0.25 - remaining * 0.5
}

private fun isBottomEdgeReady(level: BlockGetter, site: PortalSite): Boolean {
    val bottomOk = site.bottom.all { pos ->
        val state = level.getBlockState(pos)
        state.`is`(Blocks.OBSIDIAN) || (state.`is`(Blocks.LAVA) && level.getFluidState(pos).isSource)
    }
    if (!bottomOk) return false
    return isDrySturdyFloor(level, site.at(0, 0, 0)) && isDrySturdyFloor(level, site.at(0, 0, -1))
}

private fun hasInlineShore(level: BlockGetter, site: PortalSite): Boolean {
    val drain = site.at(1, 0, 1)
    val drainSpeed = level.getBlockState(drain).getDestroySpeed(level, drain)
    return (0..3).all { col -> isDrySturdyFloor(level, site.at(col, 0, 1)) } &&
        isDrySturdyFloor(level, site.at(2, 0, 2)) &&
        drainSpeed >= 0f && drainSpeed < 20f
}

private fun hasInlineAirspace(level: BlockGetter, site: PortalSite): Boolean {
    for (col in 0..3) {
        for (dy in 1..4) {
            if (!isClearPortalCell(level, site.at(col, dy, 0))) return false
            if (!isClearPortalCell(level, site.at(col, dy, -1))) return false
        }
    }
    val shoreOpen = listOf(
        site.at(0, 1, 1), site.at(0, 2, 1), site.at(0, 4, 1),
        site.at(1, 1, 1), site.at(1, 2, 1), site.at(1, 4, 1),
        site.at(2, 1, 1), site.at(2, 2, 1), site.at(2, 3, 1), site.at(2, 4, 1),
        site.at(2, 1, 2), site.at(2, 2, 2),
        site.at(3, 1, 1), site.at(3, 2, 1), site.at(3, 3, 1), site.at(3, 4, 1),
    )
    return shoreOpen.all { isClearPortalCell(level, it) }
}

private suspend fun Agent.validateInlineSupplies(): String? {
    validateWaterBucket()?.let { return it }
    if (countBuildingBlocks() < INLINE_MOLD_BLOCKS) {
        return "need at least $INLINE_MOLD_BLOCKS building blocks for inline mold"
    }
    return null
}

private suspend fun Agent.prepareInlineMoldAndSteps(site: PortalSite): String? =
    prepareInlineBaseAndDrain(site) ?: prepareInlineUpperMold(site)

private suspend fun Agent.prepareInlineBaseAndDrain(site: PortalSite): String? {
    val level = body.level
    if (goTo(Vec3.atBottomCenterOf(site.at(3, 1, 1)), 0.55) != Ending.ARRIVED) {
        return "could not reach lava pool shore at ${site.at(3, 1, 1)}"
    }
    val backAndEdge = listOf(
        site.at(0, 1, -1), site.at(1, 1, -1), site.at(2, 1, -1), site.at(3, 1, -1), site.at(3, 0, 0),
    ) + listOfNotNull(site.at(4, 0, 0).takeIf { level.getBlockState(it).`is`(Blocks.LAVA) })
    placeInlineMoldList(site, backAndEdge, "inline base")?.let { return it }
    if (goTo(Vec3.atBottomCenterOf(site.at(2, 1, 2)), 0.55) != Ending.ARRIVED) {
        return "could not step to inline shore at ${site.at(2, 1, 2)}"
    }
    val drain = site.at(1, 0, 1)
    if (!level.getBlockState(drain).canBeReplaced()) dig(drain, forDrops = false)
    castBottomObsidianPair(site)?.let { return it }
    return placeInlineMoldList(site, listOf(site.at(3, 1, 1), site.at(3, 2, 1), site.at(2, 1, 1)), "inline step")
}

private suspend fun Agent.castBottomObsidianPair(site: PortalSite): String? {
    val level = body.level
    if (site.bottom.all { level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) return null
    val waterPos = site.at(1, 1, 0)
    val poured = pourBucket(Items.WATER_BUCKET, site.at(1, 1, -1), site.front) {
        level.getFluidState(waterPos).type == Fluid.WATER
    }
    if (!poured) return "could not pour bottom water at $waterPos"
    return try {
        if (!site.bottom.all { level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) {
            tickConditional(25) { takeMovement(); site.bottom.all { level.getBlockState(it).`is`(Blocks.OBSIDIAN) } }
        }
        if (site.bottom.all { level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) null else "bottom obsidian did not form"
    } finally {
        recoverWaterInPlace(waterPos)
    }
}

private suspend fun Agent.prepareInlineUpperMold(site: PortalSite): String? {
    if (!stepToInlinePerch(site, high = false)) return "could not step onto inline step1"
    val midSpine = listOf(site.at(0, 2, -1), site.at(1, 2, -1), site.at(0, 3, -1), site.at(1, 3, -1))
    placeInlineMoldList(site, midSpine, "mid spine")?.let { return it }
    if (!stepToInlinePerch(site, high = true)) return "could not step onto inline step2"
    val topCap = listOf(site.at(1, 4, -1), site.at(0, 4, -1), site.at(0, 4, 0), site.at(2, 4, -1))
    return placeInlineMoldList(site, topCap, "top cap")
}

private suspend fun Agent.placeInlineMoldList(site: PortalSite, cells: List<BlockPos>, label: String): String? {
    for (pos in cells) {
        if (body.level.getBlockState(pos).canBeReplaced() && !placeInlineBlock(site, pos)) {
            return "could not place $label $pos"
        }
    }
    return null
}

private suspend fun Agent.castPillarsAndRightTop(site: PortalSite, lavaRadius: Int): String? {
    val level = body.level
    val rightCells = site.rightPillar.filter { !level.getBlockState(it).`is`(Blocks.OBSIDIAN) }
    val leftCells = site.leftPillar.filter { !level.getBlockState(it).`is`(Blocks.OBSIDIAN) }
    val rightTop = site.at(2, 4, 0)
    val needRightTop = !level.getBlockState(rightTop).`is`(Blocks.OBSIDIAN)
    if (rightCells.isEmpty() && leftCells.isEmpty() && !needRightTop) return null
    val waterPos = site.at(1, 4, 0)
    val poured = pourBucket(Items.WATER_BUCKET, site.at(1, 4, -1), site.front) {
        level.getFluidState(waterPos).type == Fluid.WATER
    }
    if (!poured) return "could not pour pillar curtain water at $waterPos"
    return try {
        castCurtainBatch(
            site = site,
            rightCells = rightCells,
            leftCells = leftCells,
            rightTop = rightTop,
            lavaRadius = lavaRadius,
        )
    } finally {
        recoverInlineCurtainWater(site, waterPos)
    }
}

private suspend fun Agent.castCurtainBatch(
    site: PortalSite,
    rightCells: List<BlockPos>,
    leftCells: List<BlockPos>,
    rightTop: BlockPos,
    lavaRadius: Int,
): String? {
    val level = body.level
    val firstTarget = rightCells.firstOrNull() ?: leftCells.firstOrNull() ?: rightTop
    ensureInlineLava(site, site.frame.toSet(), lavaRadius, firstTarget)
    val curtainDown = {
        level.getFluidState(site.at(1, 1, 0)).type == Fluid.WATER &&
            level.getFluidState(site.at(2, 1, 0)).type == Fluid.WATER
    }
    if (!curtainDown()) tickConditional(35) { takeMovement(); curtainDown() }
    for (cell in rightCells) {
        castInlineCell(site, cell, highPerch = false, lavaRadius = lavaRadius)?.let { return "right inline: $it" }
    }
    for (cell in leftCells) {
        castInlineCell(site, cell, highPerch = false, lavaRadius = lavaRadius)?.let { return "left inline: $it" }
    }
    if (!level.getBlockState(rightTop).`is`(Blocks.OBSIDIAN)) {
        castInlineCell(site, rightTop, highPerch = false, lavaRadius = lavaRadius)?.let { return "top-right: $it" }
    }
    return null
}

private suspend fun Agent.recoverInlineCurtainWater(site: PortalSite, waterPos: BlockPos) {
    if (!canSeeFluidFromHere(waterPos)) {
        goTo(Vec3.atBottomCenterOf(site.at(2, 1, 2)), 0.65)
    }
    recoverWaterInPlace(waterPos)
}

private suspend fun Agent.castFinalLeftTop(site: PortalSite, lavaRadius: Int): String? {
    val topCell = site.at(1, 4, 0)
    if (body.level.getBlockState(topCell).`is`(Blocks.OBSIDIAN)) return null
    val topWater = site.at(1, 4, 1)
    val stand = site.at(2, 1, 2)
    pourFinalLeftTopWater(site, stand, topWater)?.let { return it }
    return try {
        val reserved = site.frame.toSet()
        if (!ensureInlineLava(site, reserved, lavaRadius, topCell)) return "could not scoop lava for $topCell"
        if (seenPoint(site.at(0, 4, 0), site.right) == null) goTo(Vec3.atBottomCenterOf(stand), 0.75)
        val ok = pourBucket(Items.LAVA_BUCKET, site.at(0, 4, 0), site.right) {
            body.level.getBlockState(topCell).`is`(Blocks.OBSIDIAN)
        }
        if (ok) null else "could not cast obsidian at $topCell"
    } finally {
        if (body.player.eyePosition.distanceTo(Vec3.atCenterOf(topWater)) > 4.0) {
            goTo(Vec3.atBottomCenterOf(stand), 0.75)
        }
        recoverWaterInPlace(topWater)
    }
}

private suspend fun Agent.pourFinalLeftTopWater(site: PortalSite, stand: BlockPos, topWater: BlockPos): String? {
    val guards = listOf(site.at(0, 4, 1), site.at(2, 4, 1))
    if (body.player.blockPosition().distSqr(stand) > 1.0) goTo(Vec3.atBottomCenterOf(stand), 0.55)
    placeInlineMoldList(site, guards, "final top water guard")?.let { return it }
    val poured = pourBucket(Items.WATER_BUCKET, site.at(0, 4, 1), site.right) {
        body.level.getFluidState(topWater).type == Fluid.WATER
    }
    return if (poured) null else "could not pour final top water at $topWater"
}

private suspend fun Agent.castInlineCell(
    site: PortalSite,
    cell: BlockPos,
    highPerch: Boolean,
    lavaRadius: Int,
): String? {
    val reserved = site.frame.toSet()
    if (!ensureInlineLava(site, reserved, lavaRadius, cell)) return "could not scoop lava for $cell"
    val (against, face) = positionForInlineCell(site, cell, highPerch) ?: return "no click face for $cell"
    val ok = pourBucket(Items.LAVA_BUCKET, against, face) {
        body.level.getBlockState(cell).`is`(Blocks.OBSIDIAN)
    } || run {
        stepToInlinePerch(site, high = true)
        val retry = inlineCastFace(site, cell) ?: return@run false
        pourBucket(Items.LAVA_BUCKET, retry.first, retry.second) {
            body.level.getBlockState(cell).`is`(Blocks.OBSIDIAN)
        }
    }
    return if (ok) null else "could not cast obsidian at $cell via $against/$face"
}

private suspend fun Agent.positionForInlineCell(
    site: PortalSite,
    cell: BlockPos,
    highPerch: Boolean,
): Pair<BlockPos, Direction>? {
    var pair = inlineCastFace(site, cell) ?: return null
    if (seenPoint(pair.first, pair.second) != null) return pair
    val leftVantage = site.at(-1, 1, 0)
    if (cell in site.leftPillar &&
        isDrySturdyFloor(body.level, leftVantage.below()) &&
        isClearPortalCell(body.level, leftVantage) &&
        body.player.blockPosition().distSqr(leftVantage) < body.player.blockPosition().distSqr(site.at(2, 2, 1))
    ) {
        goTo(Vec3.atBottomCenterOf(leftVantage), 0.65)
        pair = inlineCastFace(site, cell) ?: return null
        if (seenPoint(pair.first, pair.second) != null) return pair
    }
    stepToInlinePerch(site, high = highPerch)
    pair = inlineCastFace(site, cell) ?: return null
    if (seenPoint(pair.first, pair.second) != null) return pair
    stepToInlinePerch(site, high = !highPerch)
    return inlineCastFace(site, cell)
}

private fun Agent.inlineCastFace(site: PortalSite, cell: BlockPos): Pair<BlockPos, Direction>? {
    val level = body.level
    val preferred = if (cell.y >= site.origin.y + 4) {
        listOf(site.front.opposite, site.right.opposite, site.right, Direction.DOWN)
    } else {
        listOf(Direction.DOWN, site.front.opposite, site.right.opposite, site.right)
    }
    val candidates = preferred.mapNotNull { offset ->
        val against = cell.relative(offset)
        val solid = !level.getBlockState(against).getCollisionShape(level, against).isEmpty
        if (solid) against to offset.opposite else null
    }
    return candidates.firstOrNull { (against, face) -> seenPoint(against, face) != null }
        ?: candidates.firstOrNull()
}

private suspend fun Agent.placeInlineBlock(site: PortalSite, pos: BlockPos): Boolean {
    val slot = buildingSlot() ?: return false
    if (body.player.boundingBox.intersects(AABB(pos))) {
        val aside = if (pos.distSqr(site.at(2, 1, 2)) >= 2.0) site.at(2, 1, 2) else site.at(0, 1, 1)
        goTo(Vec3.atBottomCenterOf(aside), 0.25)
        if (body.player.boundingBox.intersects(AABB(pos))) {
            goTo(Vec3.atBottomCenterOf(site.at(0, 1, 1)), 0.35)
        }
    }
    return placePortalBlock(slot, pos)
}
