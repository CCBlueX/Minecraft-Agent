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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Scalable cash-crop row expansion and local overflow-chest deposit helpers for [SmpFarm].
 *
 * @agent gemini-4-neon
 */
internal object SmpFarmExpansion {

    private val BAMBOO_SOILS = setOf(
        "minecraft:dirt",
        "minecraft:grass_block",
        "minecraft:podzol",
        "minecraft:coarse_dirt",
        "minecraft:mud",
        "minecraft:sand",
    )

    private val CANE_SOILS = setOf(
        "minecraft:sand",
        "minecraft:red_sand",
        "minecraft:dirt",
        "minecraft:grass_block",
        "minecraft:podzol",
        "minecraft:mud",
    )

    private val CACTUS_SOILS = setOf("minecraft:sand", "minecraft:red_sand")

    private val FARM_OVERFLOW_ITEMS: Set<Item> = setOf(
        Items.BAMBOO,
        Items.SUGAR_CANE,
        Items.CACTUS,
        Items.KELP,
        Items.DRIED_KELP,
        Items.WHEAT,
        Items.MELON_SLICE,
        Items.PUMPKIN,
        Items.CARROT,
        Items.POTATO,
    )

    private const val MAX_EXPANSION_PER_PASS = 8
    private const val MAX_CONSECUTIVE_FAILS = 2
    private const val OVERFLOW_FREE_SLOT_THRESHOLD = 6

    /**
     * Finds valid empty planting spots adjacent to existing bamboo, sugar-cane or cactus rows within [range] of
     * [center], honoring hydration for sugar cane and horizontal clearance for cactus.
     */
    fun findExpansionSpots(level: Level, center: BlockPos, range: Double, crop: Item): List<BlockPos> {
        val area = AABB(center).inflate(range, 3.0, range)
        val min = BlockPos.containing(area.minX, area.minY, area.minZ)
        val max = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
        val existing = collectExistingBases(level, min, max, crop)
        if (existing.isEmpty()) return emptyList()
        val spots = LinkedHashSet<BlockPos>()
        for (base in existing) {
            collectAdjacentSpots(level, base, center, range * range, crop, spots)
        }
        return spots.sortedBy { it.distSqr(center) }
    }

    private fun collectAdjacentSpots(
        level: Level,
        base: BlockPos,
        center: BlockPos,
        rangeSqr: Double,
        crop: Item,
        out: MutableSet<BlockPos>,
    ) {
        for (dx in -2..2) {
            for (dz in -2..2) {
                if (dx == 0 && dz == 0) continue
                if (crop == Items.BAMBOO && !keepsBambooWalkway(base, dx, dz)) continue
                val candidate = base.offset(dx, 0, dz)
                if (candidate.distSqr(center) <= rangeSqr &&
                    candidate != center &&
                    canExpandCropAt(level, candidate, crop)
                ) {
                    out += candidate
                }
            }
        }
    }

    private fun keepsBambooWalkway(base: BlockPos, dx: Int, dz: Int): Boolean =
        dz == 0 || ((base.z + dz) and 1 == 0 && ((base.x + dx) and 1 == 0))

    /**
     * Plants carried bamboo, sugar cane and cactus surplus above [options.expandReserve] onto valid adjacent soil or
     * sand blocks around [center]; returns how many new stalks were planted.
     */
    suspend fun expandRows(
        agent: Agent,
        center: BlockPos,
        options: FarmOptions,
        abort: BooleanSupplier,
    ): Int {
        if (!options.expandFarm || abort.asBoolean || !agent.body.player.isAlive) return 0
        var planted = 0
        for (crop in listOf(Items.SUGAR_CANE, Items.BAMBOO, Items.CACTUS)) {
            if (abort.asBoolean || !agent.body.player.isAlive || planted >= MAX_EXPANSION_PER_PASS) break
            planted += expandSingleCrop(agent, center, crop, options, MAX_EXPANSION_PER_PASS - planted, abort)
        }
        return planted
    }

    private suspend fun expandSingleCrop(
        agent: Agent,
        center: BlockPos,
        crop: Item,
        options: FarmOptions,
        maxBudget: Int,
        abort: BooleanSupplier,
    ): Int {
        val available = agent.body.player.inventory.countItem(crop) - options.expandReserve.coerceAtLeast(0)
        if (available <= 0) return 0
        val budget = minOf(available, maxBudget)
        var planted = 0
        var fails = 0
        for (spot in findExpansionSpots(agent.body.level, center, options.range, crop)) {
            if (planted >= budget || fails >= MAX_CONSECUTIVE_FAILS || abort.asBoolean || !agent.body.player.isAlive) {
                break
            }
            if (plantOneStalk(agent, spot, crop)) {
                planted++
                fails = 0
            } else {
                fails++
            }
        }
        return planted
    }

    private suspend fun plantOneStalk(agent: Agent, spot: BlockPos, crop: Item): Boolean {
        if (spot == agent.body.player.blockPosition()) return false
        if (!canExpandCropAt(agent.body.level, spot, crop)) return false
        val slot = agent.body.player.inventory.slotOf(ItemMatch.of(crop))
        if (slot < 0) return false
        val placed = agent.useItemOn(slot, spot.below(), Direction.UP) {
            !agent.body.level.getBlockState(spot).isAir
        }
        if (placed) waitTicks(1)
        return placed
    }

    fun hasOverflowTarget(level: Level, center: BlockPos, range: Double, chest: BlockPos?): Boolean =
        chest?.takeIf { level.getBlockState(it).`is`(Blocks.CHEST) } != null ||
            findNearbyChest(level, center, range) != null

    /**
     * Deposits overflow farm crops into [chest] (or the nearest local chest within [range]) when free inventory slots
     * drop to or below [OVERFLOW_FREE_SLOT_THRESHOLD], keeping at least one sellable stack in inventory.
     */
    suspend fun depositOverflow(
        agent: Agent,
        center: BlockPos,
        range: Double,
        chest: BlockPos?,
        abort: BooleanSupplier,
    ): Int {
        if (abort.asBoolean || !agent.body.player.isAlive) return 0
        val inventory = agent.body.player.inventory
        val freeSlots = (0 until Inventory.INVENTORY_SIZE).count { inventory.getItem(it).isEmpty }
        if (freeSlots > OVERFLOW_FREE_SLOT_THRESHOLD) return 0
        val targetChest = chest?.takeIf { agent.body.level.getBlockState(it).`is`(Blocks.CHEST) }
            ?: findNearbyChest(agent.body.level, center, range)
            ?: return 0
        if (!agent.useBlock(targetChest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var moved = 0
        val keptFirstStack = HashSet<Item>()
        try {
            val targets = menu.slots.filter { slot ->
                slot.isPlayerInventory && slot.containerSlot < Inventory.INVENTORY_SIZE &&
                    !slot.item.isEmpty && slot.item.item in FARM_OVERFLOW_ITEMS
            }
            for (slot in targets) {
                if (abort.asBoolean || agent.body.containerMenu !== menu) break
                if (keptFirstStack.add(slot.item.item)) continue
                val hasChestSpace = menu.slots.any { !it.isPlayerInventory && it.item.isEmpty }
                if (!hasChestSpace) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = inventory.getItem(slot.containerSlot).count
                moved += (before - after).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return moved
    }

    fun canExpandCropAt(level: Level, pos: BlockPos, crop: Item): Boolean {
        if (!level.getBlockState(pos).isAir || !level.getBlockState(pos.above()).isAir) return false
        val below = pos.below()
        val soilId = level.getBlockState(below).block.id
        return when (crop) {
            Items.SUGAR_CANE -> soilId in CANE_SOILS &&
                Direction.Plane.HORIZONTAL.any { level.getFluidState(below.relative(it)).type == Fluid.WATER }
            Items.BAMBOO -> soilId in BAMBOO_SOILS
            Items.CACTUS -> soilId in CACTUS_SOILS &&
                Direction.Plane.HORIZONTAL.all { level.getBlockState(pos.relative(it)).isAir }
            else -> false
        }
    }

    private fun collectExistingBases(level: Level, min: BlockPos, max: BlockPos, crop: Item): List<BlockPos> {
        val kind = when (crop) {
            Items.BAMBOO -> BlockKind.BAMBOO
            Items.SUGAR_CANE -> BlockKind.SUGAR_CANE
            Items.CACTUS -> BlockKind.CACTUS
            else -> return emptyList()
        }
        val bases = ArrayList<BlockPos>()
        for (pos in BlockPos.betweenClosed(min, max)) {
            val state = level.getBlockState(pos)
            val isSapling = crop == Items.BAMBOO && state.block.id == "minecraft:bamboo_sapling"
            if (isSapling || (state.`is`(kind) && SmpFarm.isPreservedBaseStalk(level, pos, state))) {
                bases += pos.immutable()
            }
        }
        return bases
    }

    private fun findNearbyChest(level: Level, center: BlockPos, range: Double): BlockPos? {
        val r = range.toInt().coerceAtMost(12)
        var best: BlockPos? = null
        var bestDist = Double.POSITIVE_INFINITY
        for (dy in -2..2) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    val dist = pos.distSqr(center)
                    if (dist < bestDist && level.getBlockState(pos).`is`(Blocks.CHEST)) {
                        best = pos
                        bestDist = dist
                    }
                }
            }
        }
        return best
    }
}
