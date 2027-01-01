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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.canSeeFluidFromHere
import net.ccbluex.agent.skills.gather.recoverWaterInPlace
import net.ccbluex.agent.skills.gather.scoopFluidAt
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Items

/**
 * The best place at the edge of a pool of [lava], the sources around [center], for a [PoolCast].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal fun findPoolSite(level: BlockGetter, center: BlockPos, lava: List<BlockPos>): PortalSite? {
    if (lava.size < MIN_POOL) return null
    return lava.flatMap { source ->
        PortalFrames.ORIENTATIONS.map { (right, front) ->
            PortalSite(source.relative(right.opposite), right, front, PortalKind.LAVA_POOL)
        }
    }.distinct().mapNotNull { site -> scorePool(level, site, center, lava)?.let { site to it } }
        .minByOrNull { it.second }?.first
}

/**
 * Casts at the edge of a lava pool: two lava blocks of the pool become the bottom, one curtain of water from the top
 * cools both pillars and the top right block, a second one the last block.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal class PoolCast(agent: Agent, site: PortalSite, lavaRadius: Int) : PortalCast(agent, site, lavaRadius) {

    private val shore = site.at(2, 1, 2)
    private val lowStep = site.at(2, 2, 1)
    private val highStep = site.at(3, 3, 1)

    override suspend fun cast(): String? = agent.validateWaterBucket()
        ?: checkSupplies(MOLD_BLOCKS)
        ?: castBottom()
        ?: buildMold()
        ?: castPillars()
        ?: castTopLeft()

    private suspend fun castBottom(): String? {
        if (!walk(site.at(3, 1, 1), 0.55)) return "could not reach the shore"
        val back = (0..3).map { site.at(it, 1, -1) } + site.at(3, 0, 0) +
            listOfNotNull(site.at(4, 0, 0).takeIf { level.getBlockState(it).`is`(Blocks.LAVA) })
        return build(back, shore) ?: walked(shore) ?: coolBottom()
    }

    private suspend fun coolBottom(): String? {
        val drain = site.at(1, 0, 1)
        if (!level.getBlockState(drain).canBeReplaced()) agent.dig(drain, forDrops = false)
        if (site.bottom.all(::isCast)) return null
        val water = site.at(1, 1, 0)
        pourWater(water, site.at(1, 1, -1), site.front)?.let { return it }
        tickConditional(25) { agent.takeMovement(); site.bottom.all(::isCast) }
        agent.recoverWaterInPlace(water)
        return if (site.bottom.all(::isCast)) null else "the bottom did not cool"
    }

    private suspend fun buildMold(): String? =
        build(listOf(site.at(3, 1, 1), site.at(3, 2, 1), site.at(2, 1, 1)), shore)
            ?: climbed(high = false)
            ?: build((2..3).flatMap { y -> (0..1).map { site.at(it, y, -1) } }, shore)
            ?: climbed(high = true)
            ?: build(listOf(site.at(1, 4, -1), site.at(0, 4, -1), site.at(0, 4, 0), site.at(2, 4, -1)), shore)

    private suspend fun climbed(high: Boolean): String? = if (climb(high)) null else "could not get onto the step"

    private suspend fun castPillars(): String? {
        val cells = (site.rightPillar + site.leftPillar + site.at(2, 4)).filterNot(::isCast)
        if (cells.isEmpty()) return null
        val water = site.at(1, 4)
        pourWater(water, site.at(1, 4, -1), site.front)?.let { return it }
        fetchLava(cells.first())
        tickConditional(35) {
            agent.takeMovement()
            level.getFluidState(site.at(1, 1)).type == Fluid.WATER &&
                level.getFluidState(site.at(2, 1)).type == Fluid.WATER
        }
        val error = cells.firstNotNullOfOrNull { castCell(it) }
        if (!agent.canSeeFluidFromHere(water)) walk(shore, 0.65)
        agent.recoverWaterInPlace(water)
        return error
    }

    private suspend fun castTopLeft(): String? {
        val cell = site.at(1, 4)
        if (isCast(cell)) return null
        val water = site.at(1, 4, 1)
        if (feet.distSqr(shore) > 1.0) walk(shore, 0.55)
        build(listOf(site.at(0, 4, 1), site.at(2, 4, 1)), shore)?.let { return it }
        pourWater(water, site.at(0, 4, 1), site.right)?.let { return it }
        val error = if (fetchLava(cell)) {
            pourLava(cell, listOf(site.right.opposite)) { walk(shore, 0.75) }
        } else {
            "no lava for ${cell.toShortString()}"
        }
        if (agent.body.player.eyePosition.distanceTo(Vec3.atCenterOf(water)) > 4.0) walk(shore, 0.75)
        agent.recoverWaterInPlace(water)
        return error
    }

    private suspend fun castCell(cell: BlockPos): String? {
        if (!fetchLava(cell)) return "no lava for ${cell.toShortString()}"
        val sides = listOf(Direction.DOWN, site.front.opposite, site.right.opposite, site.right)
        return pourLava(cell, if (cell.y >= site.origin.y + 4) sides.drop(1) + sides.first() else sides) {
            stepNear(cell, sides)
        }
    }

    private suspend fun stepNear(cell: BlockPos, sides: List<Direction>) {
        val beside = site.at(-1, 1, 0)
        if (cell in site.leftPillar && isDrySturdyFloor(level, beside.below()) && isClearPortalCell(level, beside) &&
            feet.distSqr(beside) < feet.distSqr(lowStep)
        ) {
            walk(beside, 0.65)
            if (clickFor(cell, sides)?.let { (pos, face) -> agent.seenPoint(pos, face) } != null) return
        }
        climb(high = false)
        if (clickFor(cell, sides)?.let { (pos, face) -> agent.seenPoint(pos, face) } == null) climb(high = true)
    }

    override suspend fun scoopInSight(bucket: Int, sources: List<BlockPos>): Boolean {
        if (super.scoopInSight(bucket, sources)) return true
        if (feet == lowStep) return false
        val fromStep = sources.filter { canScoopFrom(lowStep, it) }.minByOrNull { it.distSqr(lowStep) } ?: return false
        return climb(high = false) && agent.scoopFluidAt(bucket, fromStep, Items.LAVA_BUCKET)
    }

    override suspend fun leave(towards: BlockPos) {
        val isOnStep = feet == lowStep || feet == highStep
        if (isOnStep && towards.distSqr(feet) > 9.0 && isDrySturdyFloor(level, shore.below()) &&
            isClearPortalCell(level, shore)
        ) {
            walk(shore, 0.65)
        }
    }

    private suspend fun climb(high: Boolean): Boolean {
        val target = if (high) highStep else lowStep
        if (feet == target) return true
        if (feet.distSqr(site.at(0, 1, 1)) <= 2.0 || feet.distSqr(target) > 12.0) walk(shore, 0.65)
        walk(target, 0.45)
        if (high && !isOn(target) && feet != lowStep) {
            walk(lowStep, 0.45)
            walk(target, 0.45)
        }
        return isOn(target)
    }

    private fun isOn(step: BlockPos): Boolean = feet.y >= step.y && feet.distSqr(step) <= 1.0
}

private const val MOLD_BLOCKS = 19
private const val MIN_POOL = 10
private const val MIN_UPPER_LAVA = 8

@OptIn(ExperimentalAgentApi::class)
private fun scorePool(
    level: BlockGetter,
    site: PortalSite,
    center: BlockPos,
    lava: List<BlockPos>,
): Double? {
    if (!isBottomEdgeReady(level, site)) return null
    if (!hasShore(level, site) || !hasPoolAirspace(level, site)) return null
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

@OptIn(ExperimentalAgentApi::class)
private fun isBottomEdgeReady(level: BlockGetter, site: PortalSite): Boolean {
    val bottomOk = site.bottom.all { pos ->
        val state = level.getBlockState(pos)
        state.`is`(Blocks.OBSIDIAN) || (state.`is`(Blocks.LAVA) && level.getFluidState(pos).isSource)
    }
    if (!bottomOk) return false
    return isDrySturdyFloor(level, site.at(0, 0, 0)) && isDrySturdyFloor(level, site.at(0, 0, -1))
}

@OptIn(ExperimentalAgentApi::class)
private fun hasShore(level: BlockGetter, site: PortalSite): Boolean {
    val drain = site.at(1, 0, 1)
    val drainSpeed = level.getBlockState(drain).getDestroySpeed(level, drain)
    return (0..3).all { col -> isDrySturdyFloor(level, site.at(col, 0, 1)) } &&
        isDrySturdyFloor(level, site.at(2, 0, 2)) &&
        drainSpeed >= 0f && drainSpeed < 20f
}

@OptIn(ExperimentalAgentApi::class)
private fun hasPoolAirspace(level: BlockGetter, site: PortalSite): Boolean {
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
