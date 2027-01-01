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
import net.ccbluex.agent.skills.craft.clearCarried
import net.ccbluex.agent.skills.craft.openStation
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.EnchantmentMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BooleanSupplier

/**
 * Autonomous SMP Enchanting Table operator: bootstraps unenchanted worn armor and diamond/Netherite weapons/tools
 * using carried lapis lazuli and XP levels via [EnchantmentMenu] + [net.ccbluex.agent.skills.AgentBody.clickMenuButton]
 * on both modern 26.4.1 and 1.8.8 servers.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object EnchantingLoop {

    @JvmField
    public val ENCHANTING_TABLE_BLOCK: Block = Block.of("enchanting_table")

    @JvmField
    public val ENCHANTING_TABLE_ITEM: Item = Item.of("enchanting_table")

    @JvmField
    public val LAPIS_LAZULI: Item = Item.of("lapis_lazuli")

    private val STATION_BLOCKS: Set<Block> = setOf(ENCHANTING_TABLE_BLOCK)

    /**
     * Locates enchanting-table blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbyEnchantingTables(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> =
        GearStationSupport.findNearbyBlocks(level, center, range, STATION_BLOCKS)

    /**
     * Whether [stack] is an unenchanted diamond or Netherite armor piece, weapon or tool eligible for table enchanting
     * (excluding low-tier wood/stone/gold/iron drops so [GrindstoneLoop] blanks never ping-pong into the table).
     */
    @JvmStatic
    public fun isEnchantableGear(stack: ItemStack): Boolean {
        if (stack.isEmpty || !stack.isDamageableItem || stack.enchantments.isNotEmpty()) return false
        val id = stack.item.id
        if (!id.contains("diamond_") && !id.contains("netherite_")) return false
        if (GearScore.armorSlot(stack) != null) return true
        return id.endsWith("_sword") || id.endsWith("_pickaxe") || id.endsWith("_axe")
    }

    /**
     * Selects the highest-tier affordable enchanting row (`0..2`) on [menu] for [player] given [lapisCount] placed in
     * the lapis slot, or null when no row is affordable.
     */
    @JvmStatic
    @JvmOverloads
    public fun selectBestRow(
        menu: EnchantmentMenu,
        player: Player,
        lapisCount: Int,
        options: EnchantingOptions = EnchantingOptions(enabled = true),
    ): Int? {
        val rows = if (options.preferTopRow) listOf(2, 1, 0) else listOf(0, 1, 2)
        for (row in rows) {
            val cost = menu.costs.getOrNull(row) ?: 0
            if (cost <= 0) continue
            val requiredLapis = row + 1
            if (player.isCreative || (player.experienceLevel >= cost && lapisCount >= requiredLapis)) return row
        }
        return null
    }

    /**
     * Plans the highest-priority unenchanted gear piece to enchant for [player] under [options], or null when levels,
     * lapis lazuli or eligible unenchanted gear is unavailable.
     */
    @JvmStatic
    @JvmOverloads
    public fun planNextEnchant(
        player: Player,
        options: EnchantingOptions = EnchantingOptions(enabled = true),
    ): EnchantingPlan? {
        if (!options.enabled) return null
        if (!player.isCreative && player.experienceLevel < options.minLevel.coerceAtLeast(1)) return null
        val inv = player.inventory
        val lapisSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inv.getItem(it).`is`(LAPIS_LAZULI) }
            ?: return null
        val targetSlot = GearStationSupport.orderedGearSlots().firstOrNull { slot ->
            slot != lapisSlot && isEnchantableGear(inv.getItem(slot))
        } ?: return null
        return EnchantingPlan(targetSlot, lapisSlot)
    }

    /**
     * Whether [player] has an actionable enchanting plan and an enchanting table nearby or in inventory.
     */
    @JvmStatic
    @JvmOverloads
    public fun canEnchant(
        player: Player,
        level: Level,
        center: BlockPos = player.blockPosition(),
        options: EnchantingOptions = EnchantingOptions(enabled = true),
    ): Boolean {
        if (planNextEnchant(player, options) == null) return false
        return player.inventory.countItem(ENCHANTING_TABLE_ITEM) > 0 ||
            findNearbyEnchantingTables(level, center, options.range).isNotEmpty()
    }

    /**
     * Enchants the next eligible unenchanted armor piece or weapon at a nearby or carried enchanting table, safely
     * unequipping and re-equipping worn armor around the station session.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun enchantAtTable(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        options: EnchantingOptions = EnchantingOptions(enabled = true),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): EnchantingResult {
        if (!options.enabled || abort.asBoolean || senses.isCombatTagged) return EnchantingResult()
        val plan = planNextEnchant(agent.body.player, options) ?: return EnchantingResult()
        val prepared = GearStationSupport.prepareTargetInInventory(agent, plan.targetSlot) ?: return EnchantingResult()
        if (prepared.second != null) waitTicks(2)
        val menu = openEnchantingTable(agent, center, options)
        return try {
            if (menu == null) {
                EnchantingResult()
            } else {
                executeInEnchantingMenu(agent, menu, plan.copy(targetSlot = prepared.first), options, abort)
            }
        } finally {
            prepared.second?.let { equipSlot ->
                waitTicks(4)
                GearStationSupport.restoreArmorSlot(agent, prepared.first, equipSlot)
            }
        }
    }

    private suspend fun executeInEnchantingMenu(
        agent: Agent,
        menu: EnchantmentMenu,
        plan: EnchantingPlan,
        options: EnchantingOptions,
        abort: BooleanSupplier,
    ): EnchantingResult {
        agent.standStill()
        var enchanted = 0
        var levelsSpent = 0
        var lapisSpent = 0
        try {
            waitTicks(2)
            val gearSlot = GearStationSupport.menuSlotFor(menu, plan.targetSlot) ?: return EnchantingResult()
            val lapisMenuSlot = GearStationSupport.menuSlotFor(menu, plan.lapisSlot) ?: return EnchantingResult()
            GearStationSupport.placeIntoSlot(agent, menu, gearSlot, EnchantmentMenu.ITEM_SLOT)
            waitTicks(2)
            GearStationSupport.placeIntoSlot(agent, menu, lapisMenuSlot, EnchantmentMenu.LAPIS_SLOT)
            tickConditional(12) { abort.asBoolean || menu.costs.any { it > 0 } }
            val lapisInSlot = menu.slots.getOrNull(EnchantmentMenu.LAPIS_SLOT)?.item?.count ?: 0
            val player = agent.body.player
            val row = selectBestRow(menu, player, lapisInSlot, options)
            if (!abort.asBoolean && row != null) {
                val levelsBefore = player.experienceLevel
                agent.body.clickMenuButton(row)
                tickConditional(12) {
                    abort.asBoolean ||
                        menu.slots.getOrNull(EnchantmentMenu.ITEM_SLOT)?.item?.enchantments?.isNotEmpty() == true
                }
                val updated = menu.slots.getOrNull(EnchantmentMenu.ITEM_SLOT)?.item
                if (updated != null && !updated.isEmpty && updated.enchantments.isNotEmpty()) {
                    enchanted++
                    levelsSpent = (levelsBefore - player.experienceLevel).coerceAtLeast(row + 1)
                    val lapisAfter = menu.slots.getOrNull(EnchantmentMenu.LAPIS_SLOT)?.item?.count ?: 0
                    lapisSpent = (lapisInSlot - lapisAfter).coerceAtLeast(row + 1)
                    agent.body.clickContainer(EnchantmentMenu.ITEM_SLOT, 0, ContainerInput.QUICK_MOVE)
                    waitTicks(3)
                }
            }
        } finally {
            GearStationSupport.returnLeftoverInput(agent, menu, EnchantmentMenu.ITEM_SLOT)
            GearStationSupport.returnLeftoverInput(agent, menu, EnchantmentMenu.LAPIS_SLOT)
            agent.clearCarried(menu)
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return EnchantingResult(enchanted, levelsSpent, lapisSpent)
    }

    private suspend fun openEnchantingTable(
        agent: Agent,
        center: BlockPos,
        options: EnchantingOptions,
    ): EnchantmentMenu? {
        val near = findNearbyEnchantingTables(agent.body.level, center, options.range).firstOrNull()
        if (near != null) {
            if (agent.body.containerMenu is EnchantmentMenu) return agent.body.containerMenu as? EnchantmentMenu
            if (agent.body.containerMenu != null) agent.body.closeContainer()
            val opened = agent.useBlock(near) { agent.body.containerMenu is EnchantmentMenu }
            return if (opened) agent.body.containerMenu as? EnchantmentMenu else null
        }
        return agent.openStation(ENCHANTING_TABLE_BLOCK, ENCHANTING_TABLE_ITEM) { it is EnchantmentMenu }
            as? EnchantmentMenu
    }
}
