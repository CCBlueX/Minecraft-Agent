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

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.SectionPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.diggingSlot
import net.ccbluex.agent.skills.fight.enchantLevel
import net.ccbluex.agent.skills.gather.pickUp
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import java.util.function.IntConsumer

/**
 * Whether any ripe crop stands within [range] blocks across and [depth] up and down of [center].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.hasRipeCrop(
    range: Int = 16,
    depth: Int = range,
    center: BlockPos = body.player.blockPosition(),
): Boolean {
    val level = body.level
    val minY = maxOf(level.minY, center.y - depth)
    val maxY = minOf(level.maxY, center.y + depth)
    for (x in center.x - range..center.x + range) {
        val cx = SectionPos.blockToSectionCoord(x)
        for (z in center.z - range..center.z + range) {
            if (level.hasChunk(cx, SectionPos.blockToSectionCoord(z)) && hasRipeInColumn(level, x, z, minY, maxY)) {
                return true
            }
        }
    }
    return false
}

private fun hasRipeInColumn(level: Level, x: Int, z: Int, minY: Int, maxY: Int): Boolean {
    for (y in minY..maxY) {
        val pos = BlockPos(x, y, z)
        val state = level.getBlockState(pos)
        if (!state.isAir && Crops.isRipe(level, pos, state)) return true
    }
    return false
}

/**
 * Tends [farm] until nothing is left to do there, nearest first: harvests what is ripe and sows it again, sows empty
 * soil, uses bone meal, tills and waters new farmland, picks up the drops, and empties the harvest into the chest
 * once the inventory is full, as [Farm] allows. It clicks only blocks in sight. How many crops it harvested.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.farm(farm: Farm): Int {
    val skipped = HashSet<Any>()
    val tries = HashMap<Any, Int>()
    var harvested = 0
    var sowed = 0
    var boneMealAt = 0L
    var chest = farm.chest
    while (body.player.isAlive) {
        if (chest != null && isInventoryFull() && !deposit(chest)) chest = null
        val work = nextWork(farm, skipped, ticks >= boneMealAt) ?: break
        val done = performWork(work, farm)
        when {
            work is Work.Harvest && done -> harvested++
            work is Work.Sow && done -> sowed++
            work is Work.Fertilize -> boneMealAt = ticks + farm.boneMealDelayTicks.random()
        }
        recordWorkOutcome(work, done, tries, skipped)
        if (work !is Work.PickUp) waitTicks(farm.delayTicks.random())
    }
    listener.step("farmed: harvested $harvested, sowed $sowed")
    return harvested
}

/**
 * @agent gemini-4-neon
 */
private fun Agent.recordWorkOutcome(
    work: Work,
    done: Boolean,
    tries: MutableMap<Any, Int>,
    skipped: MutableSet<Any>,
) {
    if (!done) listener.step("farm: failed $work from ${body.player.position()}")
    val maxTries = if (done) 3 else 2
    if ((tries.merge(work.key, 1, Int::plus) ?: 1) >= maxTries) skipped += work.key
}

private suspend fun Agent.performWork(work: Work, farm: Farm): Boolean = when (work) {
    is Work.Harvest -> harvest(work.pos, farm)
    is Work.Sow -> sow(work.seed, work.soil, Direction.UP, work.soil.above())
    is Work.Fertilize -> fertilize(work.pos)
    is Work.Till -> till(work.pos)
    is Work.Water -> water(work.pos)
    is Work.PickUp -> pickUp(work.item)
}

/**
 * [farm] launched on [scope], for callers without coroutines; [done] gets how many crops it harvested.
 *
 * @agent claude-opus-5-5
 */
@ExperimentalAgentApi
@JvmOverloads
public fun Agent.farm(farm: Farm, scope: TickScope, done: IntConsumer? = null): Job =
    scope.launch { done?.accept(farm(farm)) }

/**
 * Harvests the ripe crop at [pos]: picks a berry bush, digs the rest with the most Fortune if [farm] wants it, and
 * sows a crop, nether wart or cocoa again.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.harvest(pos: BlockPos, farm: Farm): Boolean {
    val level = body.level
    val state = level.getBlockState(pos)
    if (state.`is`(BlockKind.SWEET_BERRY_BUSH)) {
        return useBlock(pos) {
            val now = level.getBlockState(pos)
            !now.`is`(BlockKind.SWEET_BERRY_BUSH) || !now.isMaxAge
        }
    }
    val fortune = if (farm.shouldUseFortune) fortuneSlot() else -1
    if (!dig(pos, forDrops = false) { if (fortune >= 0) fortune else diggingSlot(it) }) return false
    val seed = Crops.seedOf(state)
    if (!farm.canPlant || seed == null) return true
    if (state.`is`(BlockKind.COCOA)) {
        val facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING)
        sow(seed, pos.relative(facing), facing.opposite, pos)
    } else {
        sow(seed, pos.below(), Direction.UP, pos)
    }
    return true
}

/**
 * The carried slot with the most Fortune; -1 when nothing has it.
 *
 * @agent claude-opus-5-5
 */
private fun Agent.fortuneSlot(): Int =
    body.player.inventory.bestSlot { it.enchantLevel(Enchantments.FORTUNE).toDouble() }

/**
 * Sows [seed] by clicking [face] of [soil], until it grows at [crop]; false when none is carried or it did not take.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.sow(seed: Item, soil: BlockPos, face: Direction, crop: BlockPos): Boolean {
    val slot = body.player.inventory.slotOf(ItemMatch.of(seed))
    if (slot < 0) return false
    return useItemOn(slot, soil, face) { body.level.getBlockState(crop).block.asItem() == seed }
}

/**
 * Uses bone meal on the crop at [pos] until it grew.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.fertilize(pos: BlockPos): Boolean {
    val slot = body.player.inventory.slotOf(ItemMatch.of(Items.BONE_MEAL))
    if (slot < 0) return false
    val before = body.level.getBlockState(pos)
    return useItemOn(slot, pos, null) { body.level.getBlockState(pos) != before }
}

/**
 * Hoes the top of [pos] into farmland.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.till(pos: BlockPos): Boolean {
    val slot = body.player.inventory.slotOf(ItemMatch.tag(ItemTags.HOES))
    if (slot < 0) return false
    return useItemOn(slot, pos, Direction.UP) { body.level.getBlockState(pos).`is`(Blocks.FARMLAND) }
}

/**
 * Digs out [pos] and pours a water bucket into the hole, looking at its floor or a wall inside it in sight, as a
 * bucket empties next to where the look meets a block.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Agent.water(pos: BlockPos): Boolean {
    if (!dig(pos, forDrops = false)) return false
    val slot = body.player.inventory.slotOf(ItemMatch.of(Items.WATER_BUCKET))
    if (slot < 0) return false
    val insides = listOf(pos.below() to Direction.UP) +
        Direction.Plane.HORIZONTAL.map { pos.relative(it) to it.opposite }
    val (block, face) = insides.firstOrNull { (block, face) -> seenPoint(block, face) != null }
        ?: insides.first().takeIf { (block, face) -> reach(block, face) }
        ?: return false
    val level = body.level
    fun isWater() = level.getFluidState(pos).isSource
    try {
        val hotbar = hold(slot)
        aimAt(block, face, hotbar) ?: return false
        body.selectHotbarSlot(hotbar)
        useBlockOrHeld(hotbar)
        tickConditional(20) { takeMovement(); isWater() }
    } finally {
        body.releaseHotbarSlot()
    }
    return isWater()
}

private fun Agent.useBlockOrHeld(hotbar: Int) {
    body.selectHotbarSlot(hotbar)
    body.useItem(InteractionHand.MAIN_HAND)
    body.swing(InteractionHand.MAIN_HAND)
}

/**
 * Whether no main inventory slot is free.
 */
private fun Agent.isInventoryFull(): Boolean =
    (0 until Inventory.INVENTORY_SIZE).none { body.player.inventory.getItem(it).isEmpty }

/**
 * Opens [chest] and moves the harvest into it, keeping the first stack of each seed for sowing; whether a slot came
 * free.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Agent.deposit(chest: BlockPos): Boolean {
    if (!useBlock(chest) { body.containerMenu != null }) return false
    val menu = body.containerMenu ?: return false
    standStill()
    val kept = HashSet<Item>()
    try {
        for (slot in menu.slots) {
            val stack = slot.item
            if (!slot.isPlayerInventory || !Crops.isProduce(stack)) continue
            if (Crops.isSeed(stack) && kept.add(stack.item)) continue
            waitTicks(1)
            if (body.containerMenu !== menu) return false
            body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
        }
        waitTicks(2)
    } finally {
        if (body.containerMenu != null) body.closeContainer()
    }
    return !isInventoryFull()
}
