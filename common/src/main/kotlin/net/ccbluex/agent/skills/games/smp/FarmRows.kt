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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.depositStacks
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.farm.Crops
import net.ccbluex.agent.skills.farm.Farm
import net.ccbluex.agent.skills.farm.farm
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * A crop that grows up from its lowest block, so a farm of it only loses what is above.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private enum class RowCrop(val item: Item, val kind: BlockKind, vararg soils: String) {
    SUGAR_CANE(
        Items.SUGAR_CANE, BlockKind.SUGAR_CANE,
        "sand", "red_sand", "dirt", "grass_block", "podzol", "mud",
    ),
    BAMBOO(
        Items.BAMBOO, BlockKind.BAMBOO,
        "dirt", "grass_block", "podzol", "coarse_dirt", "mud", "sand",
    ),
    CACTUS(Items.CACTUS, BlockKind.CACTUS, "sand", "red_sand"),
    ;

    private val soils = soils.map { Block.of(it) }

    fun canGrow(level: Level, pos: BlockPos): Boolean {
        val soil = pos.below()
        if (!level.getBlockState(pos).isAir || !level.getBlockState(pos.above()).isAir) return false
        if (level.getBlockState(soil).block !in soils) return false
        return when (this) {
            SUGAR_CANE -> Direction.Plane.HORIZONTAL.any {
                level.getFluidState(soil.relative(it)).type == Fluid.WATER
            }
            BAMBOO -> true
            CACTUS -> Direction.Plane.HORIZONTAL.all { level.getBlockState(pos.relative(it)).isAir }
        }
    }
}

private val BAMBOO_SAPLING = Block.of("bamboo_sapling")
private val OVERFLOW = setOf(
    Items.BAMBOO, Items.SUGAR_CANE, Items.CACTUS, Items.KELP, Items.DRIED_KELP,
    Items.WHEAT, Items.MELON_SLICE, Items.PUMPKIN, Items.CARROT, Items.POTATO,
)

private fun isStalk(state: BlockState): Boolean =
    RowCrop.entries.any { state.`is`(it.kind) } || state.`is`(Blocks.KELP) || state.`is`(BlockKind.KELP_PLANT)

/**
 * The second blocks of bamboo, sugar cane, cactus and kelp, nearest first; the lowest ones stay to grow again.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.harvestableStalks(center: BlockPos, range: Double): List<BlockPos> =
    nearestBlocks(center, range.toInt(), 6, Int.MAX_VALUE) { pos, state ->
        Crops.isRipe(this, pos, state) && isStalk(state)
    }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.hasRipeCrops(): Boolean {
    val level = agent.body.level
    return level.nearestBlocks(center, options.farm.range.toInt(), 6, 1) { pos, state ->
        Crops.isRipe(level, pos, state)
    }.isNotEmpty()
}

/**
 * Cuts the stalks, closes gaps in their rows and harvests the other crops; how much it harvested.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.harvestCrops(): Int {
    val level = agent.body.level
    val around = center
    val range = options.farm.range
    var harvested = 0
    for (pos in level.harvestableStalks(around, range)) {
        if (abort.asBoolean) break
        if (!Crops.isRipe(level, pos, level.getBlockState(pos)) || !agent.dig(pos, forDrops = false)) continue
        harvested++
        waitTicks(1)
    }
    if (options.farm.replantGaps) replantGaps(around)
    val others = level.nearestBlocks(around, range.toInt(), 4, 1) { pos, state ->
        Crops.isRipe(level, pos, state) && !isStalk(state)
    }
    if (abort.asBoolean || others.isEmpty()) return harvested
    val area = AABB(around).inflate(range, 4.0, range)
    return harvested + agent.farm(Farm(area = area, chest = stash.chest, delayTicks = 1..2))
}

private suspend fun Session.replantGaps(around: BlockPos) {
    val level = agent.body.level
    for (crop in listOf(RowCrop.SUGAR_CANE, RowCrop.BAMBOO)) {
        val stalks = level
            .nearestBlocks(around, options.farm.range.toInt(), 3, Int.MAX_VALUE) { _, state -> state.`is`(crop.kind) }
            .toSet()
        val gaps = stalks.flatMap { stalk ->
            listOf(Direction.EAST, Direction.SOUTH)
                .filter { stalk.relative(it).relative(it) in stalks }
                .map { stalk.relative(it) }
        }
        for (gap in gaps.distinct()) {
            if (abort.asBoolean) return
            plant(crop, gap)
        }
    }
}

private suspend fun Session.plant(crop: RowCrop, pos: BlockPos): Boolean {
    val level = agent.body.level
    val slot = agent.body.player.inventory.slotOf(ItemMatch.of(crop.item))
    if (slot < 0 || pos == agent.body.player.blockPosition() || !crop.canGrow(level, pos)) return false
    val isPlanted = agent.useItemOn(slot, pos.below(), Direction.UP) { !level.getBlockState(pos).isAir }
    if (isPlanted) waitTicks(1)
    return isPlanted
}

private fun Session.spare(crop: RowCrop): Int =
    agent.body.player.inventory.countItem(crop.item) - options.farm.expandReserve.coerceAtLeast(0)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.canExpandFarm(): Boolean = options.farm.expandFarm &&
    RowCrop.entries.any { spare(it) > 0 && spotsFor(it, center).isNotEmpty() }

/**
 * Where [crop] can go next to what already grows, nearest first; bamboo keeps every other row free to walk.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun Session.spotsFor(crop: RowCrop, around: BlockPos): List<BlockPos> {
    val level = agent.body.level
    val range = options.farm.range
    return level
        .nearestBlocks(around, range.toInt(), 3, Int.MAX_VALUE) { pos, state ->
            state.`is`(crop.kind) && level.getBlockState(pos.below()).block !== state.block ||
                crop == RowCrop.BAMBOO && state.`is`(BAMBOO_SAPLING)
        }
        .flatMap { base ->
            (-2..2).flatMap { dx -> (-2..2).map { dz -> base.offset(dx, 0, dz) } }.filter {
                crop != RowCrop.BAMBOO || it.z == base.z || it.x % 2 == 0 && it.z % 2 == 0
            }
        }
        .distinct()
        .filter { it != around && it.distSqr(around) <= range * range && crop.canGrow(level, it) }
        .sortedBy { it.distSqr(around) }
}

/**
 * Plants a few more stalks beside the rows; how many.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.expandRows(): Int {
    val around = center
    var planted = 0
    for (crop in RowCrop.entries) {
        var left = minOf(spare(crop), 8 - planted)
        if (left <= 0) continue
        var failures = 0
        for (spot in spotsFor(crop, around)) {
            if (left == 0 || failures == 2 || abort.asBoolean) break
            if (plant(crop, spot)) {
                planted++
                left--
                failures = 0
            } else {
                failures++
            }
        }
    }
    return planted
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.overflowChest(): BlockPos? {
    val level = agent.body.level
    return stash.chest?.takeIf { level.getBlockState(it).`is`(Blocks.CHEST) }
        ?: level.nearestBlocks(center, options.farm.range.toInt().coerceAtMost(12), 2, 1) { _, state ->
            state.`is`(Blocks.CHEST)
        }.firstOrNull()
}

/**
 * Puts the harvest into a chest, all but one stack of each crop.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.storeProduce(): Int {
    val kept = HashSet<Item>()
    return agent.atContainer(overflowChest() ?: return 0, abort) { menu ->
        agent.depositStacks(menu, abort) { it.item.item in OVERFLOW && !kept.add(it.item.item) }
    }
}
