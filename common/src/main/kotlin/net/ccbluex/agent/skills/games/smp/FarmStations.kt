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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.craft.FUEL
import net.ccbluex.agent.skills.craft.INPUT
import net.ccbluex.agent.skills.craft.clearCarried
import net.ccbluex.agent.skills.craft.countOf
import net.ccbluex.agent.skills.craft.moveInto
import net.ccbluex.agent.skills.craft.openStation
import net.ccbluex.agent.skills.craft.prepareSmelt
import net.ccbluex.agent.skills.craft.takeResult
import net.ccbluex.agent.skills.craft.waitSmeltAndRefill
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BiPredicate

internal val SMELT_FUELS: List<Item> = listOf(
    Items.COAL, Items.CHARCOAL, Items.DRIED_KELP_BLOCK, Items.BLAZE_ROD,
    Items.BAMBOO_BLOCK, Items.BAMBOO, Items.STICK,
)

private val HOPPER = Block.of("hopper")
private val BARREL = Block.of("barrel")
private val BLAST_FURNACE = Block.of("blast_furnace")

private val SMELTER_FUELS = listOf(Items.DRIED_KELP_BLOCK, Items.COAL_BLOCK) + SMELT_FUELS
private val DRYING_FUELS = listOf(Items.DRIED_KELP_BLOCK) + (SMELT_FUELS - Items.BLAZE_ROD)
private val SMOKED = listOf(Items.KELP, Items.POTATO)
private val BLASTED = listOf(Items.RAW_IRON, Item.of("raw_gold"), Item.of("ancient_debris"))
private val COLLECTED = GOODS + setOf(Items.CHARCOAL, Item.of("netherite_scrap"), Item.of("stone"))

/**
 * The blocks around [around] the farm uses, nearest first.
 *
 * @agent claude-opus-5-6
 */
internal fun Session.stationsNear(
    around: BlockPos,
    depth: Int,
    match: BiPredicate<BlockPos, BlockState>,
): List<BlockPos> {
    val range = options.farm.range
    return agent.body.level
        .nearestBlocks(around, range.toInt().coerceIn(1, 16), depth, Int.MAX_VALUE, match)
        .filter { it.distSqr(around) <= range * range }
}

private fun Session.smelters(around: BlockPos): List<BlockPos> = stationsNear(around, 3) { _, state ->
    state.`is`(Blocks.SMOKER) || state.`is`(Blocks.FURNACE) || state.`is`(BLAST_FURNACE)
}

/**
 * The chests and barrels a hopper fills.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.hopperChests(around: BlockPos): List<BlockPos> {
    val level = agent.body.level
    return stationsNear(around, 3) { pos, state ->
        (state.`is`(BlockKind.CHEST) || state.`is`(BARREL)) &&
            Direction.entries.any { it != Direction.DOWN && isHopperInto(level, pos, it) }
    }
}

private fun isHopperInto(level: Level, chest: BlockPos, side: Direction): Boolean {
    val state = level.getBlockState(chest.relative(side))
    if (!state.`is`(HOPPER)) return false
    return (state.getOptionalValue(BlockStateProperties.FACING) ?: Direction.DOWN) == side.opposite
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.hasSmelterWork(): Boolean = agent.body.player.inventory.freeSlots > 2 &&
    (options.farm.dryKelp && smelters(center).isNotEmpty() || hopperChests(center).isNotEmpty())

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.emptyHopperChests(around: BlockPos): Int {
    var collected = 0
    for (chest in hopperChests(around)) {
        if (abort.asBoolean || agent.body.player.inventory.freeSlots <= 2) break
        collected += agent.atContainer(chest, abort) { menu ->
            agent.withdrawStacks(menu, abort, keepFree = 2) { it.item.item in COLLECTED || Eat.isFood(it.item) }
        }
    }
    return collected
}

/**
 * Empties the hopper chests, then the smelters, and loads those again; how many items it moved.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.serviceSmelters(): Int {
    val level = agent.body.level
    val smelters = smelters(center).sortedByDescending { level.getBlockState(it).`is`(Blocks.SMOKER) }
    var moved = emptyHopperChests(center)
    for (pos in smelters) {
        val state = level.getBlockState(pos)
        val inputs = when {
            state.`is`(Blocks.SMOKER) -> SMOKED
            state.`is`(BLAST_FURNACE) -> BLASTED
            else -> SMOKED + BLASTED
        }
        moved += agent.atContainer(pos, abort) { if (it is FurnaceMenu) agent.service(it, inputs) else 0 }
    }
    return moved
}

private suspend fun Agent.service(menu: FurnaceMenu, inputs: List<Item>): Int {
    val taken = if (body.player.inventory.freeSlots > 1) takeResult(menu) else 0
    if (taken > 0) waitTicks(1)
    val fuel = topUp(menu, FUEL, SMELTER_FUELS, 4)
    if (fuel > 0) waitTicks(1)
    val input = topUp(menu, INPUT, inputs, 64)
    clearCarried(menu)
    return taken + fuel + input
}

private fun Agent.topUp(menu: FurnaceMenu, slot: Int, items: List<Item>, full: Int): Int {
    val loaded = menu.slots[slot].item
    val item = items.firstOrNull { (loaded.isEmpty || loaded.`is`(it)) && countOf(setOf(it)) > 0 } ?: return 0
    return moveInto(menu, setOf(item), slot, minOf(full - loaded.count, 16))
}

/**
 * Dries up to [count] of the carried kelp in a smoker, or a furnace without one; how much dried kelp it took out.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.dryKelp(count: Int): Int {
    val kelp = minOf(count, agent.countOf(setOf(Items.KELP)))
    if (kelp <= 0 || abort.asBoolean) return 0
    agent.openStation(Blocks.SMOKER, Items.SMOKER) { it is FurnaceMenu }
        ?: agent.openStation(Blocks.FURNACE, Items.FURNACE) { it is FurnaceMenu }
        ?: return 0
    val menu = agent.body.containerMenu as? FurnaceMenu ?: return 0
    return try {
        agent.standStill()
        var taken = agent.takeResult(menu)
        if (agent.prepareSmelt(menu, setOf(Items.KELP), kelp, DRYING_FUELS) > 0) {
            agent.waitSmeltAndRefill(menu, DRYING_FUELS, abort)
            waitTicks(1)
            taken += agent.takeResult(menu)
        }
        taken
    } finally {
        (agent.body.containerMenu as? FurnaceMenu)?.let(agent::clearCarried)
        agent.body.closeContainer()
    }
}
