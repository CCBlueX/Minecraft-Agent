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

package net.ccbluex.agent.skills.farm

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.fits
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import kotlin.math.floor

/**
 * The work nearest the eyes on [farm], leaving out what is [skipped] and drops before any crop; without walking, only
 * what is in reach and sight.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
internal fun Agent.nextWork(farm: Farm, skipped: Set<Any>, canFertilize: Boolean): Work? {
    waterSpot(farm)?.let(Work::Water)?.takeIf { it.key !in skipped }?.let { return it }
    val eye = body.player.eyePosition
    val found = ArrayList<Pair<Work, Vec3>>()
    collectBlockWork(farm, skipped, canFertilize, found)
    collectPickUpWork(farm, skipped, found)
    found.sortBy { it.second.distanceToSqr(eye) + if (it.first is Work.PickUp) PICK_UP_LAST else 0.0 }
    return found.firstOrNull { (work, _) -> canPerformWork(farm, work) }?.first
}

private fun Agent.collectBlockWork(
    farm: Farm,
    skipped: Set<Any>,
    canFertilize: Boolean,
    found: MutableList<Pair<Work, Vec3>>,
) {
    val level = body.level
    val inventory = body.player.inventory
    val seeds = (0 until Inventory.INVENTORY_SIZE)
        .map { inventory.getItem(it) }
        .filter(Crops::isSeed)
        .map { it.item }
        .distinct()
    val sows = farm.canPlant && seeds.isNotEmpty()
    val fertilizes = farm.canUseBoneMeal && canFertilize && inventory.slotOf(ItemMatch.of(Items.BONE_MEAL)) >= 0
    val tills = farm.canTill && inventory.slotOf(ItemMatch.tag(ItemTags.HOES)) >= 0
    val area = farm.area
    val from = BlockPos.containing(area.minX, area.minY, area.minZ)
    val to = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
    for (cursor in BlockPos.betweenClosed(from, to)) {
        val state = level.getBlockState(cursor)
        if (state.isAir) continue
        val pos = cursor.immutable()
        val entry = when {
            Crops.isRipe(level, pos, state) -> Work.Harvest(pos) to Vec3.atCenterOf(pos)
            fertilizes && Crops.isFertile(level, pos, state) -> Work.Fertilize(pos) to Vec3.atCenterOf(pos)
            sows && (state.`is`(BlockTags.SUPPORTS_CROPS) || state.`is`(BlockTags.SUPPORTS_NETHER_WART)) ->
                seedFor(pos, seeds)?.let { Work.Sow(pos, it) to Vec3.atCenterOf(pos.above()) }
            tills && Crops.isTillable(level, pos, state) -> Work.Till(pos) to Vec3.atCenterOf(pos.above())
            else -> null
        }
        if (entry != null && entry.first.key !in skipped) found += entry
    }
}

private fun Agent.collectPickUpWork(
    farm: Farm,
    skipped: Set<Any>,
    found: MutableList<Pair<Work, Vec3>>,
) {
    if (!farm.canWalk || farm.pickUp == null) return
    val player = body.player
    val inventory = player.inventory
    for (item in body.level.getEntitiesOfClass(ItemEntity::class.java, farm.area)) {
        if (item.isAlive && (item.id to Work.PickUp::class) !in skipped && farm.pickUp.matches(item.item) &&
            inventory.fits(item.item) && item.distanceTo(player) <= farm.pickUpRadius
        ) {
            found += Work.PickUp(item) to item.position()
        }
    }
}

private fun Agent.canPerformWork(farm: Farm, work: Work): Boolean {
    if (farm.canWalk && (work !is Work.Sow || farm.canWalkToPlant)) return true
    return when (work) {
        is Work.Harvest -> seenPoint(work.pos, null) != null
        is Work.Sow -> seenPoint(work.soil, Direction.UP) != null
        is Work.Fertilize -> seenPoint(work.pos, null) != null
        is Work.Till -> seenPoint(work.pos, Direction.UP) != null
        is Work.Water -> seenPoint(work.pos, null) != null
        is Work.PickUp -> false
    }
}

private fun Agent.seedFor(soil: BlockPos, seeds: List<Item>): Item? {
    val level = body.level
    if (!level.getBlockState(soil.above()).isAir) return null
    val beside = Direction.Plane.HORIZONTAL.map { level.getBlockState(soil.above().relative(it)).block.asItem() }
    val ordered = seeds.sortedByDescending { it in beside }
    return ordered.firstOrNull { Crops.canSow(level, soil, it) }
}

/**
 * @agent claude-opus-5-6
 */
private fun Agent.waterSpot(farm: Farm): BlockPos? {
    if (!farm.canWalk || !farm.canHydrate) return null
    if (body.player.inventory.slotOf(ItemMatch.of(Items.WATER_BUCKET)) < 0) return null
    val level = body.level
    val area = farm.area
    val center = area.center
    var pos = BlockPos.containing(center.x, area.maxY, center.z)
    while (pos.y > floor(area.minY) && level.getBlockState(pos).isAir) pos = pos.below()
    val state = level.getBlockState(pos)
    if (!state.`is`(Blocks.FARMLAND) && !state.`is`(BlockTags.TURNS_INTO_FARMLAND)) return null
    if (Crops.isWatered(level, pos) || level.environment(pos).waterEvaporates) return null
    val walls = Direction.Plane.HORIZONTAL.map { pos.relative(it) } + pos.below()
    return pos.takeIf { walls.all { level.getBlockState(it).isSolidRender } }
}

private const val PICK_UP_LAST = 400.0
