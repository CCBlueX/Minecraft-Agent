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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.SCRATCH_SLOT
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory

/**
 * Type of anvil operation planned by [AnvilUpgrade].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class AnvilActionKind {
    APPLY_BOOK,
    COMBINE_BOOKS,
    COMBINE_GEAR,
    REPAIR_MATERIAL,
}

/**
 * Controls autonomous SMP anvil enchanting and gear combining/repair loops.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AnvilOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val range: Double = 16.0,
    public val maxLevelCost: Int = 30,
    public val repairDurabilityThreshold: Double = 0.55,
    public val retryCooldownTicks: Int = 60,
) {
    public companion object {
        @JvmField
        public val DISABLED: AnvilOptions = AnvilOptions(enabled = false)
    }
}

/**
 * Planned anvil combine or enchant action targeting player inventory slot [targetSlot] (`0..35` main, `36..39` worn
 * armor) with sacrifice/book slot [sacrificeSlot] (`0..35`).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AnvilPlan @JvmOverloads constructor(
    public val kind: AnvilActionKind,
    public val targetSlot: Int,
    public val sacrificeSlot: Int,
    public val enchantmentId: String? = null,
)

/**
 * Summary of one autonomous [AnvilUpgrade.upgradeAtAnvil] execution.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class AnvilUpgradeResult @JvmOverloads constructor(
    public val booksApplied: Int = 0,
    public val itemsRepaired: Int = 0,
    public val levelsSpent: Int = 0,
    public val booksMerged: Int = 0,
) {
    /**
     * Whether any enchanted book was applied or merged, or any gear piece was repaired/combined.
     */
    public val didUpgrade: Boolean
        get() = booksApplied > 0 || itemsRepaired > 0 || booksMerged > 0
}

/**
 * Shared gear-station slot helpers used by [AnvilUpgrade], [SmithingUpgrade] and [EnchantingLoop]: scans station
 * blocks, temporarily unequips worn armor cleanly to inventory, transfers items into/out of station slots, and
 * re-equips upgraded armor onto its original [EquipmentSlot].
 *
 * @agent gemini-4-neon
 */
internal object GearStationSupport {

    private const val SCAN_CAP = 16
    private const val SCAN_Y = 4

    val WORN_PRIORITY: List<EquipmentSlot> = listOf(
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.HEAD,
        EquipmentSlot.FEET,
    )

    fun orderedGearSlots(): List<Int> =
        WORN_PRIORITY.map(GearScore::wornIndex) + (0 until Inventory.INVENTORY_SIZE).toList()

    fun findNearbyBlocks(level: Level, center: BlockPos, range: Double, blocks: Set<Block>): List<BlockPos> {
        val r = range.toInt().coerceIn(1, SCAN_CAP)
        val maxSqr = range * range
        val found = ArrayList<BlockPos>()
        for (dy in -SCAN_Y..SCAN_Y) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) <= maxSqr && level.getBlockState(pos).block in blocks) found += pos
                }
            }
        }
        found.sortBy { it.distSqr(center) }
        return found
    }

    fun prepareTargetInInventory(agent: Agent, targetSlot: Int): Pair<Int, EquipmentSlot?>? {
        if (targetSlot < Inventory.INVENTORY_SIZE) return targetSlot to null
        val equipSlot = equipmentSlotFor(targetSlot) ?: return null
        val inv = agent.body.player.inventory
        val emptyHotbar = (0 until Inventory.SELECTION_SIZE).firstOrNull { inv.getItem(it).isEmpty }
        if (emptyHotbar != null) {
            agent.body.swapWithHotbar(GearScore.wornIndex(equipSlot), emptyHotbar)
            return emptyHotbar to equipSlot
        }
        val emptyMain = (Inventory.SELECTION_SIZE until Inventory.INVENTORY_SIZE)
            .firstOrNull { inv.getItem(it).isEmpty }
            ?: return null
        agent.body.swapWithHotbar(emptyMain, SCRATCH_SLOT)
        agent.body.swapWithHotbar(GearScore.wornIndex(equipSlot), SCRATCH_SLOT)
        agent.body.swapWithHotbar(emptyMain, SCRATCH_SLOT)
        return emptyMain to equipSlot
    }

    fun restoreArmorSlot(agent: Agent, expectedSlot: Int, target: EquipmentSlot) {
        val inv = agent.body.player.inventory
        val slot = if (GearScore.armorSlot(inv.getItem(expectedSlot)) == target) {
            expectedSlot
        } else {
            (0 until Inventory.INVENTORY_SIZE)
                .filter { GearScore.armorSlot(inv.getItem(it)) == target }
                .maxByOrNull { GearScore.armorScore(inv.getItem(it)) }
                ?: return
        }
        val hotbar = if (slot < Inventory.SELECTION_SIZE) {
            slot
        } else {
            val spare = (0 until Inventory.SELECTION_SIZE).firstOrNull { inv.getItem(it).isEmpty } ?: SCRATCH_SLOT
            agent.body.swapWithHotbar(slot, spare)
            spare
        }
        agent.body.swapWithHotbar(GearScore.wornIndex(target), hotbar)
    }

    fun placeIntoSlot(agent: Agent, menu: ContainerMenu, fromMenuSlot: Int, stationSlot: Int) {
        agent.body.clickContainer(fromMenuSlot, 0, ContainerInput.PICKUP)
        agent.body.clickContainer(stationSlot, 0, ContainerInput.PICKUP)
        if (!menu.carried.isEmpty) agent.body.clickContainer(fromMenuSlot, 0, ContainerInput.PICKUP)
    }

    fun returnLeftoverInput(agent: Agent, menu: ContainerMenu, stationSlot: Int) {
        if (menu.slots.getOrNull(stationSlot)?.item?.isEmpty == false) {
            agent.body.clickContainer(stationSlot, 0, ContainerInput.QUICK_MOVE)
        }
    }

    fun menuSlotFor(menu: ContainerMenu, invSlot: Int): Int? = menu.slots.firstOrNull {
        it.isPlayerInventory && it.containerSlot == invSlot
    }?.index

    private fun equipmentSlotFor(invSlot: Int): EquipmentSlot? = when (invSlot - Inventory.INVENTORY_SIZE) {
        0 -> EquipmentSlot.FEET
        1 -> EquipmentSlot.LEGS
        2 -> EquipmentSlot.CHEST
        3 -> EquipmentSlot.HEAD
        else -> null
    }
}
