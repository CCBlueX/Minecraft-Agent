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
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.canSeeFluidFromHere
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.tryScoopLoop
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items

private const val MIN_RAVINE_LAVA = 6
private val RAVINE_ORIENTATIONS = listOf(
    Direction.EAST to Direction.SOUTH, Direction.EAST to Direction.NORTH,
    Direction.SOUTH to Direction.EAST, Direction.SOUTH to Direction.WEST,
)

/**
 * Underwater ocean magma-ravine portal casting geometry: [site] is the 4 by 5 portal frame submerged in water,
 * [airPocketPos] is the floor-level breathing pocket (door or block hood), and [lavaFloorY] is the Y level of the
 * ravine lava pool beneath the magma floor.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MagmaRavineSite(
    public val site: PortalSite,
    public val airPocketPos: BlockPos,
    public val lavaFloorY: Int,
)

/**
 * Scans within [radius] horizontally and [depth] vertically of [center] for an underwater ocean magma-ravine floor
 * (magma blocks / lava sources directly beneath water) suitable for zero-water-bucket underwater portal casting.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public fun PortalFrames.findMagmaRavineSite(
    level: BlockGetter, center: BlockPos, radius: Int = 24, depth: Int = 16,
): MagmaRavineSite? {
    val lava = level.nearestBlocks(center, radius, depth, 64) { pos, state ->
        state.`is`(Blocks.LAVA) && level.getFluidState(pos).isSource
    }
    if (lava.size < MIN_RAVINE_LAVA) return null
    val checked = HashSet<PortalSite>()
    var best: Pair<MagmaRavineSite, Double>? = null
    for (source in lava) {
        val above = level.getBlockState(source.above())
        val frameY = if (above.`is`(Blocks.MAGMA_BLOCK) || above.`is`(Blocks.OBSIDIAN)) source.y + 1 else source.y
        for ((right, front) in RAVINE_ORIENTATIONS) {
            val origin = BlockPos(source.x, frameY, source.z).relative(right.opposite, 1)
            val site = PortalSite(origin, right, front)
            if (!checked.add(site)) continue
            val candidate = evaluateRavineSite(level, site, source.y, center, lava) ?: continue
            if (best == null || candidate.second < best.second) best = candidate
        }
    }
    return best?.first
}

/**
 * Casts a complete Nether portal underwater at a magma ravine [ravine]: places a door (or block hood) at
 * [MagmaRavineSite.airPocketPos] for an air pocket, scoops lava from the ravine floor and pours directly into the
 * surrounding ocean water to form all missing obsidian frame blocks without any water bucket or mold tower, seals
 * and dries the 2 by 3 opening, and ignites the portal.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.castMagmaRavinePortal(ravine: MagmaRavineSite, lavaRadius: Int = 16): PortalResult {
    val site = ravine.site
    if (site.isLit(body.level)) return PortalResult.Lit(site)
    if (body.player.position().distanceTo(Vec3.atBottomCenterOf(ravine.airPocketPos)) > 2.0) {
        goTo(Vec3.atBottomCenterOf(ravine.airPocketPos), 1.5)
    }
    createAirPocket(ravine)
    placeCarriedObsidian(site)
    if (!site.isFrameComplete(body.level)) castRavineFrame(ravine, lavaRadius)?.let { return PortalResult.Failed(it) }
    if (!site.isFrameComplete(body.level)) return PortalResult.Failed("magma ravine frame incomplete")
    dryRavineInterior(site)
    return if (lightNetherPortal(site)) PortalResult.Lit(site) else PortalResult.Built(site)
}

private fun evaluateRavineSite(
    level: BlockGetter, site: PortalSite, lavaFloorY: Int, center: BlockPos, lava: List<BlockPos>,
): Pair<MagmaRavineSite, Double>? {
    if (!hasSubmergedFrameSpace(level, site)) return null
    val pocket = site.at(1, 1, 1)
    if (!level.getBlockState(pocket.below()).isFaceSturdy(level, pocket.below(), Direction.UP)) return null
    val nearLava = lava.count { it.distSqr(pocket) <= 144.0 }
    if (nearLava < MIN_RAVINE_LAVA) return null
    val score = pocket.distSqr(center) * 0.25 - nearLava * 0.5
    return MagmaRavineSite(site, pocket, lavaFloorY) to score
}

private fun hasSubmergedFrameSpace(level: BlockGetter, site: PortalSite): Boolean {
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

private suspend fun Agent.createAirPocket(ravine: MagmaRavineSite) {
    val pocket = ravine.airPocketPos
    val doorSlot = doorSlot()
    if (doorSlot != null && body.level.getBlockState(pocket).canBeReplaced()) {
        val aside = ravine.site.at(2, 1, 1)
        if (body.player.blockPosition() == pocket) goTo(Vec3.atBottomCenterOf(aside), 0.6)
        placePortalBlock(doorSlot, pocket)
        return
    }
    val hood = ravine.site.at(1, 3, 1)
    val slot = buildingSlot() ?: return
    if (body.level.getBlockState(hood).canBeReplaced()) placePortalBlock(slot, hood)
    goTo(Vec3.atBottomCenterOf(pocket), 0.45)
}

private suspend fun Agent.castRavineFrame(ravine: MagmaRavineSite, lavaRadius: Int): String? {
    val site = ravine.site
    val ordered = site.bottom + (1..3).flatMap { y -> listOf(site.at(0, y, 0), site.at(3, y, 0)) }
    for (cell in ordered.filterNot { body.level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) {
        castRavineCell(ravine, cell, lavaRadius)?.let { return it }
    }
    return castRavineTopBar(ravine, lavaRadius)
}

private suspend fun Agent.castRavineTopBar(ravine: MagmaRavineSite, lavaRadius: Int): String? {
    val site = ravine.site
    val level = body.level
    if (site.topBar.all { level.getBlockState(it).`is`(Blocks.OBSIDIAN) }) return null
    val corner = site.at(0, 4, 0)
    if (level.getBlockState(corner).canBeReplaced()) {
        val slot = buildingSlot() ?: return "need 1 corner block for ravine top bar"
        if (seenPoint(site.at(0, 3, 0), Direction.UP) == null) climbRavineStep(site, high = true)
        if (!placePortalBlock(slot, corner)) return "could not place ravine top corner $corner"
    }
    for (cell in site.topBar) {
        if (level.getBlockState(cell).`is`(Blocks.OBSIDIAN)) continue
        castRavineCell(ravine, cell, lavaRadius)?.let { return it }
    }
    return null
}

private suspend fun Agent.castRavineCell(ravine: MagmaRavineSite, cell: BlockPos, lavaRadius: Int): String? {
    val level = body.level
    val state = level.getBlockState(cell)
    if (state.`is`(Blocks.MAGMA_BLOCK) && !dig(cell, forDrops = false)) return "could not clear magma at $cell"
    if (level.getBlockState(cell).`is`(Blocks.OBSIDIAN)) return null
    val reserved = ravine.site.frame.toSet()
    if (!ensureRavineLava(ravine, reserved, lavaRadius)) return "could not scoop ravine lava for $cell"
    var (against, face) = ravineCastFace(ravine.site, cell) ?: return "no click face for ravine cell $cell"
    if (seenPoint(against, face) == null) {
        positionForRavineCell(ravine.site, cell)
        val refreshed = ravineCastFace(ravine.site, cell) ?: return "no click face for ravine cell $cell"
        against = refreshed.first
        face = refreshed.second
    }
    val ok = pourBucket(Items.LAVA_BUCKET, against, face) { level.getBlockState(cell).`is`(Blocks.OBSIDIAN) } || run {
        climbRavineStep(ravine.site, high = cell.y >= ravine.site.origin.y + 3)
        val retry = ravineCastFace(ravine.site, cell) ?: return@run false
        pourBucket(Items.LAVA_BUCKET, retry.first, retry.second) { level.getBlockState(cell).`is`(Blocks.OBSIDIAN) }
    }
    return if (ok) null else "could not cast ravine obsidian at $cell"
}

private suspend fun Agent.positionForRavineCell(site: PortalSite, cell: BlockPos) {
    if (cell.y >= site.origin.y + 3) return climbRavineStep(site, high = cell.y >= site.origin.y + 4)
    val col = if (cell.distSqr(site.at(0, 1, 0)) <= cell.distSqr(site.at(3, 1, 0))) 0 else 3
    val level = body.level
    val stand = listOf(site.at(col, 1, 2), site.at(2, 1, 1), site.at(1, 1, 2)).firstOrNull { pos ->
        level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP) &&
            isClearPortalCell(level, pos) && isClearPortalCell(level, pos.above())
    } ?: return
    goTo(Vec3.atBottomCenterOf(stand), 0.55)
}

private suspend fun Agent.climbRavineStep(site: PortalSite, high: Boolean) {
    val step1Block = site.at(2, 1, 2)
    val step2Top = site.at(3, 2, 2)
    val base = listOf(site.at(2, 0, 2), step1Block)
    val blocks = if (high) base + listOf(site.at(3, 0, 2), site.at(3, 1, 2), step2Top) else base
    for (pos in blocks) {
        if (!body.level.getBlockState(pos).canBeReplaced()) continue
        if (body.player.blockPosition() == pos) goTo(Vec3.atBottomCenterOf(site.at(2, 1, 1)), 0.55)
        placePortalBlock(buildingSlot() ?: break, pos)
    }
    val perch1 = step1Block.above()
    if (body.player.blockPosition() != perch1 && (!high || body.player.blockPosition() != step2Top.above())) {
        goTo(Vec3.atBottomCenterOf(perch1), 0.45)
    }
    if (high) goTo(Vec3.atBottomCenterOf(step2Top.above()), 0.45)
}

private suspend fun Agent.ensureRavineLava(ravine: MagmaRavineSite, reserved: Set<BlockPos>, radius: Int): Boolean {
    if (slotOfItem(Items.LAVA_BUCKET) != null) return true
    val bucket = slotOfItem(Items.BUCKET) ?: return false
    val level = body.level
    val pocket = ravine.airPocketPos
    val standSpots = ravineFloorStands(ravine)
    val floorStand = standSpots.firstOrNull() ?: pocket
    if (body.player.blockY != ravine.site.origin.y + 1 || body.player.blockPosition().distSqr(floorStand) > 9.0) {
        goTo(Vec3.atBottomCenterOf(floorStand), 0.85)
    }
    val sources = level.nearestBlocks(pocket, radius, 6, 48) { pos, state ->
        pos !in reserved && state.`is`(Blocks.LAVA) && level.getFluidState(pos).isSource
    }
    if (sources.filter { canSeeFluidFromHere(it) }.take(6).any { scoopRavineSource(bucket, it) }) return true
    if (scoopFromFloorStands(ravine, bucket, sources, standSpots)) return true
    val pos = body.player.blockPosition()
    return sources.filter { level.getBlockState(it.above()).isAir && level.getFluidState(it.above(2)).isEmpty }
        .sortedBy { it.distSqr(pos) }.take(4).any { scoopRavineSource(bucket, it) }
}

private suspend fun Agent.scoopRavineSource(bucket: Int, source: BlockPos): Boolean {
    val point = Vec3(source.x + 0.5, source.y + 0.82, source.z + 0.5)
    if (!canSeeFluidFromHere(source, point)) {
        val stand = body.player.blockPosition()
        val edge = Vec3(
            stand.x + 0.5 + (source.x - stand.x).coerceIn(-1, 1) * 0.28,
            stand.y.toDouble(),
            stand.z + 0.5 + (source.z - stand.z).coerceIn(-1, 1) * 0.28,
        )
        tickConditional(8) {
            val delta = edge.subtract(body.player.position())
            if (canSeeFluidFromHere(source, point) || !body.player.isAlive || delta.horizontalDistance() <= 0.12) {
                return@tickConditional true
            }
            body.look(ViewRotation.fromVector(delta), LookPurpose.STEER)
            press(Input.EMPTY.copy(forward = true, sneak = true), exact = false)
            false
        }
    }
    return tryScoopLoop(bucket, source, point, Items.LAVA_BUCKET, body.player.inventory.countItem(Items.LAVA_BUCKET))
}

private fun Agent.ravineFloorStands(ravine: MagmaRavineSite): List<BlockPos> {
    val level = body.level
    val candidates = listOf(
        ravine.site.at(3, 1, 2), ravine.site.at(2, 1, 2), ravine.site.at(2, 1, 3),
        ravine.site.at(1, 1, 3), ravine.site.at(1, 1, 2), ravine.site.at(0, 1, 2), ravine.site.at(0, 1, 3),
    )
    return candidates.filter { pos ->
        level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP) &&
            isClearPortalCell(level, pos) && isClearPortalCell(level, pos.above())
    }
}

private suspend fun Agent.scoopFromFloorStands(
    ravine: MagmaRavineSite, bucket: Int, sources: List<BlockPos>, standSpots: List<BlockPos>,
): Boolean {
    val level = body.level
    for (stand in standSpots) {
        if (body.player.blockPosition() != stand) goTo(Vec3.atBottomCenterOf(stand), 0.35)
        if (body.player.blockPosition().distSqr(stand) > 1.0) continue
        val exposed = sources.filter {
            it.above().distSqr(stand.below()) <= 1.0 &&
                level.getBlockState(it.above()).isAir && level.getFluidState(it.above(2)).isEmpty
        }
        if (exposed.any { scoopRavineSource(bucket, it) }) return true
        if (scoopLavaUnderMagma(ravine, bucket, sources)) return true
    }
    return false
}

private suspend fun Agent.scoopLavaUnderMagma(ravine: MagmaRavineSite, bucket: Int, sources: List<BlockPos>): Boolean {
    for (source in sortedRavineMagma(ravine, sources).take(8)) {
        val magma = source.above()
        val visible = seenPoint(magma, Direction.UP) != null || seenPoint(magma, null) != null
        if (!visible || !dig(magma, forDrops = false)) continue
        val scooped = scoopRavineSource(bucket, source)
        if (scooped && body.level.getBlockState(magma).canBeReplaced()) {
            buildingSlot()?.let { placePortalBlock(it, magma, allowWalk = false) }
        }
        if (scooped) return true
    }
    return false
}

private fun Agent.sortedRavineMagma(ravine: MagmaRavineSite, sources: List<BlockPos>): List<BlockPos> {
    val level = body.level
    val playerPos = body.player.blockPosition()
    val site = ravine.site
    val stepRow = setOf(site.at(2, 0, 2), site.at(3, 0, 2), site.at(2, 0, 3), site.at(3, 0, 3))
    val outerRow = setOf(site.at(0, 0, 3), site.at(1, 0, 3))
    val floorCenter = playerPos.below()
    return sources.filter {
        val above = it.above()
        above != floorCenter && above != ravine.airPocketPos.below() && above.distSqr(floorCenter) <= 1.0 &&
            level.getBlockState(above).`is`(Blocks.MAGMA_BLOCK) && level.getFluidState(it.above(2)).isEmpty
    }.sortedWith(
        compareBy<BlockPos> { if (it.above() in stepRow) 0 else if (it.above() in outerRow) 1 else 2 }
            .thenBy { if (seenPoint(it.above(), Direction.UP) != null) 0 else 1 }
            .thenBy { it.distSqr(playerPos) },
    )
}

private fun Agent.ravineCastFace(site: PortalSite, cell: BlockPos): Pair<BlockPos, Direction>? {
    val level = body.level
    val preferred = if (cell.y >= site.origin.y + 4) {
        listOf(site.right.opposite, site.right, Direction.DOWN, site.front.opposite)
    } else {
        listOf(Direction.DOWN, site.right.opposite, site.right, site.front.opposite, site.front)
    }
    val candidates = preferred.mapNotNull { dir ->
        val p = cell.relative(dir)
        if (!level.getBlockState(p).getCollisionShape(level, p).isEmpty) p to dir.opposite else null
    }
    return candidates.firstOrNull { (against, face) -> seenPoint(against, face) != null } ?: candidates.firstOrNull()
}

private suspend fun Agent.dryRavineInterior(site: PortalSite) {
    val level = body.level
    if (site.interior.all { level.getFluidState(it).isEmpty && level.getBlockState(it).isAir }) return
    val workSpot = site.at(2, 1, 1)
    if (isPassableRavineCell(level, workSpot)) goTo(Vec3.atBottomCenterOf(workSpot), 0.15)
    val col2 = (1..3).map { site.at(2, it, 0) }
    val col1 = (1..3).map { site.at(1, it, 0) }
    val frontTops = listOf(site.at(2, 3, 1), site.at(1, 3, 1))
        .filter { level.getFluidState(it).type == Fluid.WATER && !level.getBlockState(it).`is`(BlockKind.DOOR) }
    sealWaterCells(col2.map { it.relative(site.front.opposite) })
    dryRavineCells(col2, frontTops)
    val dryCol = site.at(2, 1, 0)
    if (col1.any { !level.getFluidState(it).isEmpty }) {
        if (isPassableRavineCell(level, dryCol)) goTo(Vec3.atBottomCenterOf(dryCol), 0.15)
        sealWaterCells(col1.map { it.relative(site.front.opposite) })
        dryRavineCells(col1, emptyList())
        if (isPassableRavineCell(level, workSpot)) goTo(Vec3.atBottomCenterOf(workSpot), 0.15)
    }
    val remaining = site.interior.filter { !level.getFluidState(it).isEmpty }
    if (remaining.isNotEmpty()) dryRavineCells(remaining, emptyList())
}

private fun isPassableRavineCell(level: BlockGetter, pos: BlockPos): Boolean =
    listOf(pos, pos.above()).all { level.getBlockState(it).getCollisionShape(level, it).isEmpty }

private suspend fun Agent.sealWaterCells(cells: List<BlockPos>) {
    for (cell in cells.filter { body.level.getFluidState(it).type == Fluid.WATER }) {
        placePortalBlock(buildingSlot() ?: break, cell, allowWalk = false)
    }
}

private suspend fun Agent.dryRavineCells(cells: List<BlockPos>, sealsAfter: List<BlockPos>) {
    val filled = cells.filter { cell ->
        !body.level.getFluidState(cell).isEmpty &&
            placePortalBlock(buildingSlot() ?: return@filter false, cell, allowWalk = false)
    }
    sealWaterCells(sealsAfter)
    for (cell in filled) dig(cell, forDrops = false)
}

private fun Agent.doorSlot(): Int? = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
    body.player.inventory.getItem(it).item.block?.`is`(BlockKind.DOOR) == true
}
