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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.buildingSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.canSeeFluidFromHere
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.slotOfItem
import net.ccbluex.agent.skills.gather.tryScoopLoop
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items

/**
 * The best place under water over a magma ravine within [radius] blocks of [center] for a [RavineCast].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal fun findRavineSite(level: BlockGetter, center: BlockPos, radius: Int): PortalSite? {
    val lava = level.nearestBlocks(center, radius, 16, 64) { pos, state ->
        state.`is`(Blocks.LAVA) && level.getFluidState(pos).isSource
    }
    return lava.flatMap { source ->
        val above = level.getBlockState(source.above())
        val floor = if (above.`is`(Blocks.MAGMA_BLOCK) || above.`is`(Blocks.OBSIDIAN)) source.above() else source
        PortalFrames.ORIENTATIONS.map { (right, front) ->
            PortalSite(floor.relative(right.opposite), right, front, PortalKind.RAVINE)
        }
    }.distinct().mapNotNull { site -> scoreRavine(level, site, center, lava)?.let { site to it } }
        .minByOrNull { it.second }?.first
}

/**
 * Casts under water: a door or a hood of blocks holds air to breathe, the sea cools every bucket of lava where it is
 * poured, and blocks push the water out of the opening at the end.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal class RavineCast(agent: Agent, site: PortalSite, lavaRadius: Int) : PortalCast(agent, site, lavaRadius) {

    private val pocket = site.at(1, 1, 1)
    private val stands = listOf(
        site.at(3, 1, 2), site.at(2, 1, 2), site.at(2, 1, 3), site.at(1, 1, 3), site.at(1, 1, 2), site.at(0, 1, 2),
        site.at(0, 1, 3),
    )

    override suspend fun cast(): String? {
        if (agent.body.player.position().distanceTo(Vec3.atBottomCenterOf(pocket)) > 2.0) walk(pocket, 1.5)
        if (agent.slotOfItem(Items.BUCKET) == null) pourWater(pocket.above(), pocket.below(), Direction.UP)
        holdAir()
        val sides = site.bottom + (1..3).flatMap { listOf(site.at(0, it), site.at(3, it)) }
        val error = sides.firstNotNullOfOrNull { castCell(it) } ?: castTop()
        if (error == null) dryInterior()
        return error
    }

    private suspend fun holdAir() {
        val door = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            agent.body.player.inventory.getItem(it).item.block?.`is`(BlockKind.DOOR) == true
        }
        if (door != null && level.getBlockState(pocket).canBeReplaced()) {
            if (feet == pocket) walk(site.at(2, 1, 1), 0.6)
            agent.placePortalBlock(door, pocket)
            return
        }
        build(listOf(site.at(1, 3, 1)), pocket)
        walk(pocket, 0.45)
    }

    private suspend fun castTop(): String? {
        if (site.topBar.all(::isCast)) return null
        val corner = site.at(0, 4)
        if (level.getBlockState(corner).canBeReplaced() &&
            agent.seenPoint(site.at(0, 3), Direction.UP) == null
        ) {
            climb(high = true)
        }
        return build(listOf(corner), pocket) ?: site.topBar.firstNotNullOfOrNull { castCell(it) }
    }

    private suspend fun castCell(cell: BlockPos): String? {
        val isMagma = level.getBlockState(cell).`is`(Blocks.MAGMA_BLOCK)
        if (isMagma && !agent.dig(cell, forDrops = false)) return "could not dig the magma at ${cell.toShortString()}"
        if (isCast(cell)) return null
        if (!scoopLava()) return "no lava for ${cell.toShortString()}"
        val beside = listOf(site.right.opposite, site.right)
        val sides = if (cell.y >= site.origin.y + 4) {
            beside + Direction.DOWN + site.front.opposite
        } else {
            listOf(Direction.DOWN) + beside + site.front.opposite + site.front
        }
        return pourLava(cell, sides) { stepNear(cell) }
    }

    private suspend fun stepNear(cell: BlockPos) {
        if (cell.y >= site.origin.y + 3) return climb(high = cell.y >= site.origin.y + 4)
        val column = if (cell.distSqr(site.at(0, 1)) <= cell.distSqr(site.at(3, 1))) 0 else 3
        listOf(site.at(column, 1, 2), site.at(2, 1, 1), site.at(1, 1, 2)).firstOrNull(::isDryStand)
            ?.let { walk(it, 0.55) }
    }

    private suspend fun climb(high: Boolean) {
        val step = site.at(2, 1, 2)
        val upper = site.at(3, 2, 2)
        val blocks = listOf(site.at(2, 0, 2), step) +
            if (high) listOf(site.at(3, 0, 2), site.at(3, 1, 2), upper) else emptyList()
        build(blocks, site.at(2, 1, 1))
        if (feet != step.above() && (!high || feet != upper.above())) walk(step.above(), 0.45)
        if (high) walk(upper.above(), 0.45)
    }

    private fun isDryStand(pos: BlockPos): Boolean =
        level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP) &&
            isClearPortalCell(level, pos) && isClearPortalCell(level, pos.above())

    private fun isOpenLava(source: BlockPos): Boolean =
        level.getBlockState(source.above()).isAir && level.getFluidState(source.above(2)).isEmpty

    private suspend fun scoopLava(): Boolean {
        if (agent.slotOfItem(Items.LAVA_BUCKET) != null) return true
        val bucket = agent.slotOfItem(Items.BUCKET) ?: return false
        val dry = stands.filter(::isDryStand)
        val stand = dry.firstOrNull() ?: pocket
        if (feet.y != site.origin.y + 1 || feet.distSqr(stand) > 9.0) walk(stand, 0.85)
        val sources = level.nearestBlocks(pocket, lavaRadius, 6, 48) { pos, state ->
            pos !in site.frame && state.`is`(Blocks.LAVA) && level.getFluidState(pos).isSource
        }
        return sources.filter { agent.canSeeFluidFromHere(it) }.take(6).any { scoop(bucket, it) } ||
            dry.any { scoopFrom(it, bucket, sources) } ||
            sources.filter(::isOpenLava).sortedBy { it.distSqr(feet) }.take(4).any { scoop(bucket, it) }
    }

    private suspend fun scoopFrom(stand: BlockPos, bucket: Int, sources: List<BlockPos>): Boolean {
        if (feet != stand) walk(stand, 0.35)
        if (feet.distSqr(stand) > 1.0) return false
        val open = sources.filter { it.above().distSqr(stand.below()) <= 1.0 && isOpenLava(it) }
        return open.any { scoop(bucket, it) } || scoopUnderMagma(bucket, sources)
    }

    private suspend fun scoop(bucket: Int, source: BlockPos): Boolean {
        val point = Vec3(source.x + 0.5, source.y + 0.82, source.z + 0.5)
        if (!agent.canSeeFluidFromHere(source, point)) {
            val stand = agent.body.player.blockPosition()
            val edge = Vec3(
                stand.x + 0.5 + (source.x - stand.x).coerceIn(-1, 1) * 0.28,
                stand.y.toDouble(),
                stand.z + 0.5 + (source.z - stand.z).coerceIn(-1, 1) * 0.28,
            )
            tickConditional(8) {
                val delta = edge.subtract(agent.body.player.position())
                if (agent.canSeeFluidFromHere(source, point) || !agent.body.player.isAlive ||
                    delta.horizontalDistance() <= 0.12
                ) {
                    return@tickConditional true
                }
                agent.body.look(ViewRotation.fromVector(delta), LookPurpose.STEER)
                agent.press(Input.EMPTY.copy(forward = true, sneak = true), exact = false)
                false
            }
        }
        return agent.tryScoopLoop(bucket, source, point, Items.LAVA_BUCKET, before = 0)
    }

    private suspend fun scoopUnderMagma(bucket: Int, sources: List<BlockPos>): Boolean {
        for (source in magmaInReach(sources).take(8)) {
            val magma = source.above()
            val visible = agent.seenPoint(magma, Direction.UP) != null || agent.seenPoint(magma, null) != null
            if (!visible || !agent.dig(magma, forDrops = false)) continue
            val scooped = scoop(bucket, source)
            if (scooped && level.getBlockState(magma).canBeReplaced()) {
                agent.buildingSlot()?.let { agent.placePortalBlock(it, magma, allowWalk = false) }
            }
            if (scooped) return true
        }
        return false
    }

    private fun magmaInReach(sources: List<BlockPos>): List<BlockPos> {
        val stepRow = setOf(site.at(2, 0, 2), site.at(3, 0, 2), site.at(2, 0, 3), site.at(3, 0, 3))
        val outerRow = setOf(site.at(0, 0, 3), site.at(1, 0, 3))
        val floorCenter = feet.below()
        return sources.filter {
            val above = it.above()
            above != floorCenter && above != pocket.below() && above.distSqr(floorCenter) <= 1.0 &&
                level.getBlockState(above).`is`(Blocks.MAGMA_BLOCK) && level.getFluidState(it.above(2)).isEmpty
        }.sortedWith(
            compareBy<BlockPos> { if (it.above() in stepRow) 0 else if (it.above() in outerRow) 1 else 2 }
                .thenBy { if (agent.seenPoint(it.above(), Direction.UP) != null) 0 else 1 }
                .thenBy { it.distSqr(feet) },
        )
    }

    private suspend fun dryInterior() {
        if (site.interior.all { level.getFluidState(it).isEmpty && level.getBlockState(it).isAir }) return
        val workSpot = site.at(2, 1, 1)
        if (isPassable(workSpot)) walk(workSpot, 0.15)
        val col2 = (1..3).map { site.at(2, it, 0) }
        val col1 = (1..3).map { site.at(1, it, 0) }
        val frontTops = listOf(site.at(2, 3, 1), site.at(1, 3, 1))
            .filter { level.getFluidState(it).type == Fluid.WATER && !level.getBlockState(it).`is`(BlockKind.DOOR) }
        fillWater(col2.map { it.relative(site.front.opposite) })
        dry(col2, frontTops)
        val dryCol = site.at(2, 1, 0)
        if (col1.any { !level.getFluidState(it).isEmpty }) {
            if (isPassable(dryCol)) walk(dryCol, 0.15)
            fillWater(col1.map { it.relative(site.front.opposite) })
            dry(col1, emptyList())
            if (isPassable(workSpot)) walk(workSpot, 0.15)
        }
        val remaining = site.interior.filter { !level.getFluidState(it).isEmpty }
        if (remaining.isNotEmpty()) dry(remaining, emptyList())
    }

    private fun isPassable(pos: BlockPos): Boolean =
        listOf(pos, pos.above()).all { level.getBlockState(it).getCollisionShape(level, it).isEmpty }

    private suspend fun fillWater(cells: List<BlockPos>): List<BlockPos> =
        cells.filter { level.getFluidState(it).type == Fluid.WATER }.filter { cell ->
            agent.buildingSlot()?.let { agent.placePortalBlock(it, cell, allowWalk = false) } == true
        }

    private suspend fun dry(cells: List<BlockPos>, sealsAfter: List<BlockPos>) {
        val filled = fillWater(cells)
        fillWater(sealsAfter)
        for (cell in filled) agent.dig(cell, forDrops = false)
    }
}

private const val MIN_RAVINE_LAVA = 6

@OptIn(ExperimentalAgentApi::class)
private fun scoreRavine(level: BlockGetter, site: PortalSite, center: BlockPos, lava: List<BlockPos>): Double? {
    val pocket = site.at(1, 1, 1)
    if (!hasSubmergedSpace(level, site)) return null
    if (!level.getBlockState(pocket.below()).isFaceSturdy(level, pocket.below(), Direction.UP)) return null
    val near = lava.count { it.distSqr(pocket) <= 144.0 }
    return if (near < MIN_RAVINE_LAVA) null else pocket.distSqr(center) * 0.25 - near * 0.5
}

@OptIn(ExperimentalAgentApi::class)
private fun hasSubmergedSpace(level: BlockGetter, site: PortalSite): Boolean {
    val cells = site.leftPillar + site.rightPillar + site.topBar + site.interior
    val floorSupport = listOf(site.at(0, 0, 0), site.at(3, 0, 0), site.at(1, -1, 0), site.at(2, -1, 0))
    val waterFrame = (site.bottom + site.leftPillar + site.rightPillar + site.topBar).all {
        level.getBlockState(it).`is`(Blocks.OBSIDIAN) || hasWaterForCast(level, it)
    }
    return waterFrame && floorSupport.none { level.getBlockState(it).isAir } &&
        cells.all { level.getBlockState(it).let { s -> s.`is`(Blocks.OBSIDIAN) || s.canBeReplaced() } }
}

private fun hasWaterForCast(level: BlockGetter, pos: BlockPos): Boolean =
    level.getFluidState(pos).type == Fluid.WATER ||
        Direction.entries.any { it != Direction.DOWN && level.getFluidState(pos.relative(it)).type == Fluid.WATER }
