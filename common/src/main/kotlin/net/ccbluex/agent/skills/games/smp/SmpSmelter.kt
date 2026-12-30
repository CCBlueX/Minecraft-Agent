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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.burnTicks
import net.ccbluex.agent.skills.craft.carried
import net.ccbluex.agent.skills.craft.clearCarried
import net.ccbluex.agent.skills.craft.click
import net.ccbluex.agent.skills.craft.countOf
import net.ccbluex.agent.skills.craft.putBack
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Summary of one auto-smelter and hopper-collection maintenance pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SmelterServiceResult @JvmOverloads constructor(
    public val itemsCollected: Int = 0,
    public val fuelLoaded: Int = 0,
    public val inputsLoaded: Int = 0,
) {
    /**
     * Whether any collection, refueling or loading work happened during this pass.
     */
    public val didWork: Boolean
        get() = itemsCollected > 0 || fuelLoaded > 0 || inputsLoaded > 0
}

/**
 * Hopper-fed collection chest harvesting, smoker/furnace auto-refueling, raw input feeding and finished-stack
 * extraction helpers backing [SmpFarm].
 *
 * @agent gemini-4-neon
 */
internal object SmpSmelter {

    private const val INPUT_SLOT = 0
    private const val FUEL_SLOT = 1
    private const val RESULT_SLOT = 2
    private const val MIN_FREE_SLOTS = 2
    private const val MAX_INPUT_BATCH = 16
    private const val SCAN_LIMIT = 16
    private const val SCAN_Y_RANGE = 3

    private val HOPPER_BLOCK: Block = Block.of("hopper")
    private val BLAST_FURNACE_BLOCK: Block = Block.of("blast_furnace")
    private val BARREL_BLOCK: Block = Block.of("barrel")
    private val RAW_GOLD: Item = Item.of("raw_gold")
    private val ANCIENT_DEBRIS: Item = Item.of("ancient_debris")
    private val NETHERITE_SCRAP: Item = Item.of("netherite_scrap")
    private val STONE_ITEM: Item = Item.of("stone")

    private val SMELTER_FUELS: List<Item> = listOf(
        Items.DRIED_KELP_BLOCK,
        Items.COAL_BLOCK,
        Items.COAL,
        Items.CHARCOAL,
        Items.BLAZE_ROD,
        Items.BAMBOO_BLOCK,
        Items.BAMBOO,
        Items.STICK,
    )

    private val SMOKER_INPUTS: Set<Item> = setOf(Items.KELP, Items.POTATO)
    private val FURNACE_INPUTS: Set<Item> = setOf(Items.KELP, Items.RAW_IRON, RAW_GOLD, ANCIENT_DEBRIS, Items.POTATO)
    private val BLAST_INPUTS: Set<Item> = setOf(Items.RAW_IRON, RAW_GOLD, ANCIENT_DEBRIS)

    private val COLLECTIBLE_OUTPUTS: Set<Item> = setOf(
        Items.DRIED_KELP,
        Items.DRIED_KELP_BLOCK,
        Items.IRON_INGOT,
        Items.GOLD_INGOT,
        NETHERITE_SCRAP,
        Items.CHARCOAL,
        Items.BAMBOO,
        Items.BAMBOO_BLOCK,
        Items.SUGAR_CANE,
        Items.CACTUS,
        Items.KELP,
        Items.WHEAT,
        Items.MELON_SLICE,
        Items.PUMPKIN,
        Items.CARROT,
        Items.POTATO,
        Items.BEETROOT,
        Items.BREAD,
        STONE_ITEM,
        Items.COBBLESTONE,
    )

    fun findHopperCollectionChests(level: Level, center: BlockPos, range: Double): List<BlockPos> {
        val r = range.toInt().coerceIn(1, SCAN_LIMIT)
        val found = ArrayList<BlockPos>()
        val maxDistSqr = range * range
        for (dy in -SCAN_Y_RANGE..SCAN_Y_RANGE) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) > maxDistSqr) continue
                    val state = level.getBlockState(pos)
                    if (isCollectionContainer(state) && isFedByHopper(level, pos)) found += pos
                }
            }
        }
        found.sortBy { it.distSqr(center) }
        return found
    }

    fun findSmelters(level: Level, center: BlockPos, range: Double): List<BlockPos> {
        val r = range.toInt().coerceIn(1, SCAN_LIMIT)
        val found = ArrayList<BlockPos>()
        val maxDistSqr = range * range
        for (dy in -SCAN_Y_RANGE..SCAN_Y_RANGE) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) > maxDistSqr) continue
                    if (isSmelterBlock(level.getBlockState(pos))) found += pos
                }
            }
        }
        found.sortWith(
            compareByDescending<BlockPos> { level.getBlockState(it).`is`(Blocks.SMOKER) }
                .thenBy { it.distSqr(center) },
        )
        return found
    }

    fun hasServiceableStations(
        level: Level,
        center: BlockPos,
        range: Double,
        includeSmelters: Boolean = true,
    ): Boolean = findHopperCollectionChests(level, center, range).isNotEmpty() ||
        (includeSmelters && findSmelters(level, center, range).isNotEmpty())

    suspend fun collectHopperChests(
        agent: Agent,
        center: BlockPos,
        range: Double,
        abort: BooleanSupplier,
    ): Int {
        if (abort.asBoolean || !agent.body.player.isAlive) return 0
        var collected = 0
        for (chest in findHopperCollectionChests(agent.body.level, center, range)) {
            if (abort.asBoolean || !agent.body.player.isAlive || freeSlots(agent) <= MIN_FREE_SLOTS) break
            collected += pullOutputsFromChest(agent, chest, abort)
        }
        return collected
    }

    suspend fun serviceSmelters(
        agent: Agent,
        center: BlockPos,
        range: Double,
        minFuelItems: Int,
        abort: BooleanSupplier,
    ): SmelterServiceResult {
        if (abort.asBoolean || !agent.body.player.isAlive) return SmelterServiceResult()
        var collected = collectHopperChests(agent, center, range, abort)
        var fuelLoaded = 0
        var inputsLoaded = 0
        for (station in findSmelters(agent.body.level, center, range)) {
            if (abort.asBoolean || !agent.body.player.isAlive) break
            val state = agent.body.level.getBlockState(station)
            val pass = serviceSingleSmelter(agent, station, state, minFuelItems.coerceAtLeast(1), abort)
            collected += pass.itemsCollected
            fuelLoaded += pass.fuelLoaded
            inputsLoaded += pass.inputsLoaded
        }
        return SmelterServiceResult(collected, fuelLoaded, inputsLoaded)
    }

    private suspend fun pullOutputsFromChest(agent: Agent, chest: BlockPos, abort: BooleanSupplier): Int {
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var pulled = 0
        try {
            val targets = menu.slots.filter { slot ->
                !slot.isPlayerInventory && isCollectibleStack(slot.item)
            }
            for (slot in targets) {
                if (abort.asBoolean || agent.body.containerMenu !== menu || freeSlots(agent) <= MIN_FREE_SLOTS) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = menu.slots.firstOrNull { it.index == slot.index }?.item?.count ?: 0
                pulled += (before - after).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return pulled
    }

    private suspend fun serviceSingleSmelter(
        agent: Agent,
        station: BlockPos,
        state: BlockState,
        minFuelItems: Int,
        abort: BooleanSupplier,
    ): SmelterServiceResult {
        if (!agent.useBlock(station) { agent.body.containerMenu is FurnaceMenu || abort.asBoolean }) {
            return SmelterServiceResult()
        }
        val menu = agent.body.containerMenu as? FurnaceMenu ?: return SmelterServiceResult()
        agent.standStill()
        var collected = 0
        var fuelLoaded = 0
        var inputsLoaded = 0
        try {
            if (freeSlots(agent) > 1) {
                collected = takeResult(agent, menu)
                if (collected > 0) waitTicks(1)
            }
            fuelLoaded = topUpFuel(agent, menu, minFuelItems)
            if (fuelLoaded > 0) waitTicks(1)
            inputsLoaded = topUpInput(agent, menu, state)
            if (inputsLoaded > 0) waitTicks(1)
        } finally {
            (agent.body.containerMenu as? FurnaceMenu)?.let { agent.clearCarried(it) }
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return SmelterServiceResult(collected, fuelLoaded, inputsLoaded)
    }

    private fun topUpFuel(agent: Agent, menu: FurnaceMenu, minFuelItems: Int): Int {
        val currentFuel = menu.slots[FUEL_SLOT].item
        val deficit = (minFuelItems - currentFuel.count).coerceAtLeast(0)
        if (deficit <= 0) return 0
        val allowedFuel = if (!currentFuel.isEmpty) {
            listOf(currentFuel.item).filter { burnTicks(it) > 0 && agent.countOf(setOf(it)) > 0 }
        } else {
            SMELTER_FUELS.filter { burnTicks(it) > 0 && agent.countOf(setOf(it)) > 0 }
        }
        val chosen = allowedFuel.firstOrNull() ?: return 0
        return moveInto(agent, menu, setOf(chosen), FUEL_SLOT, deficit)
    }

    private fun topUpInput(agent: Agent, menu: FurnaceMenu, state: BlockState): Int {
        val allowed = when {
            state.`is`(Blocks.SMOKER) -> SMOKER_INPUTS
            state.block == BLAST_FURNACE_BLOCK -> BLAST_INPUTS
            else -> FURNACE_INPUTS
        }
        val current = menu.slots[INPUT_SLOT].item
        val targetItem = if (!current.isEmpty) {
            current.item.takeIf { it in allowed } ?: return 0
        } else {
            allowed.firstOrNull { agent.countOf(setOf(it)) > 0 } ?: return 0
        }
        val maxStack = if (current.isEmpty) 64 else current.maxStackSize
        val room = (maxStack - current.count).coerceAtMost(MAX_INPUT_BATCH)
        if (room <= 0) return 0
        return moveInto(agent, menu, setOf(targetItem), INPUT_SLOT, room)
    }

    fun moveInto(agent: Agent, menu: ContainerMenu, items: Set<Item>, target: Int, amount: Int): Int {
        var left = amount
        while (left > 0) {
            val source = carried(menu).firstOrNull { it.item.item in items } ?: break
            agent.body.click(menu, source.index, 0, ContainerInput.PICKUP)
            if (menu.carried.count <= left) {
                left -= menu.carried.count
                agent.body.click(menu, target, 0, ContainerInput.PICKUP)
            } else {
                repeat(left) { agent.body.click(menu, target, 1, ContainerInput.PICKUP) }
                left = 0
            }
            agent.putBack(menu, source)
            if (!menu.carried.isEmpty) break
        }
        return amount - left
    }

    fun takeResult(agent: Agent, menu: FurnaceMenu): Int {
        val result = menu.slots[RESULT_SLOT].item
        if (result.isEmpty) return 0
        val count = result.count
        agent.body.click(menu, RESULT_SLOT, 0, ContainerInput.QUICK_MOVE)
        return count
    }

    private fun isCollectionContainer(state: BlockState): Boolean =
        state.`is`(BlockKind.CHEST) || state.block == BARREL_BLOCK

    private fun isSmelterBlock(state: BlockState): Boolean =
        state.`is`(Blocks.SMOKER) || state.`is`(Blocks.FURNACE) || state.block == BLAST_FURNACE_BLOCK

    private fun isFedByHopper(level: Level, containerPos: BlockPos): Boolean {
        val aboveState = level.getBlockState(containerPos.above())
        if (aboveState.block == HOPPER_BLOCK) {
            val facing = aboveState.getOptionalValue(BlockStateProperties.FACING)
            if (facing == null || facing == Direction.DOWN) return true
        }
        return Direction.Plane.HORIZONTAL.any { dir ->
            val neighbor = level.getBlockState(containerPos.relative(dir))
            neighbor.block == HOPPER_BLOCK &&
                neighbor.getOptionalValue(BlockStateProperties.FACING) == dir.opposite
        }
    }

    private fun isCollectibleStack(stack: ItemStack): Boolean =
        !stack.isEmpty && (stack.item in COLLECTIBLE_OUTPUTS || Eat.isFood(stack))

    private fun freeSlots(agent: Agent): Int {
        val inv = agent.body.player.inventory
        return (0 until Inventory.INVENTORY_SIZE).count { inv.getItem(it).isEmpty }
    }
}
