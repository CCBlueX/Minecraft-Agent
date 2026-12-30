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
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.SmithingMenu
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Autonomous SMP Smithing Table operator: upgrades worn diamond armor and carried diamond swords/tools into Netherite
 * using `netherite_upgrade_smithing_template` + `netherite_ingot` while preserving enchantments and re-equipping worn
 * armor cleanly. Automatically reports unsupported on [Mechanics.V1_8] where Smithing Tables do not exist.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object SmithingUpgrade {

    @JvmField
    public val SMITHING_TABLE_BLOCK: Block = Block.of("smithing_table")

    @JvmField
    public val SMITHING_TABLE_ITEM: Item = Item.of("smithing_table")

    @JvmField
    public val NETHERITE_UPGRADE_TEMPLATE: Item = Item.of("netherite_upgrade_smithing_template")

    @JvmField
    public val NETHERITE_INGOT: Item = Item.of("netherite_ingot")

    @JvmField
    public val DIAMOND_TO_NETHERITE: Map<Item, Item> = mapOf(
        Items.DIAMOND_CHESTPLATE to Item.of("netherite_chestplate"),
        Items.DIAMOND_LEGGINGS to Item.of("netherite_leggings"),
        Items.DIAMOND_HELMET to Item.of("netherite_helmet"),
        Items.DIAMOND_BOOTS to Item.of("netherite_boots"),
        Items.DIAMOND_SWORD to Item.of("netherite_sword"),
        Items.DIAMOND_PICKAXE to Item.of("netherite_pickaxe"),
        Items.DIAMOND_AXE to Item.of("netherite_axe"),
        Items.DIAMOND_SHOVEL to Item.of("netherite_shovel"),
        Item.of("diamond_hoe") to Item.of("netherite_hoe"),
    )

    private val STATION_BLOCKS: Set<Block> = setOf(SMITHING_TABLE_BLOCK)

    /**
     * Whether [level]'s game version supports Smithing Table Netherite upgrades (false on 1.8.8).
     */
    @JvmStatic
    public fun isSupported(level: Level): Boolean = level.mechanics != Mechanics.V1_8

    /**
     * Locates smithing-table blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbySmithingTables(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> =
        if (!isSupported(level)) {
            emptyList()
        } else {
            GearStationSupport.findNearbyBlocks(level, center, range, STATION_BLOCKS)
        }

    /**
     * Plans the highest-priority diamond-to-Netherite upgrade available for [player] (worn armor `CHEST -> LEGS ->
     * HEAD -> FEET` before carried swords and tools), or null when template, ingot or diamond gear is missing.
     */
    @JvmStatic
    @JvmOverloads
    public fun planNextUpgrade(
        player: Player,
        options: SmithingOptions = SmithingOptions(enabled = true),
    ): SmithingPlan? {
        if (!options.enabled) return null
        val inv = player.inventory
        val templateSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            inv.getItem(it).`is`(NETHERITE_UPGRADE_TEMPLATE)
        } ?: return null
        val ingotSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            inv.getItem(it).`is`(NETHERITE_INGOT)
        } ?: return null
        for (slot in GearStationSupport.orderedGearSlots()) {
            val gear = inv.getItem(slot)
            if (gear.isEmpty) continue
            val output = DIAMOND_TO_NETHERITE[gear.item] ?: continue
            return SmithingPlan(slot, templateSlot, ingotSlot, output)
        }
        return null
    }

    /**
     * Whether [level] supports smithing, [player] has an actionable upgrade plan, and a smithing table is reachable or
     * carried in inventory.
     */
    @JvmStatic
    @JvmOverloads
    public fun canUpgrade(
        player: Player,
        level: Level,
        center: BlockPos = player.blockPosition(),
        options: SmithingOptions = SmithingOptions(enabled = true),
    ): Boolean {
        if (!isSupported(level) || planNextUpgrade(player, options) == null) return false
        return player.inventory.countItem(SMITHING_TABLE_ITEM) > 0 ||
            findNearbySmithingTables(level, center, options.range).isNotEmpty()
    }

    /**
     * Executes the next planned diamond-to-Netherite upgrade at a nearby or carried smithing table, safely unequipping
     * and re-equipping worn armor around the station session.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun upgradeAtSmithingTable(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        options: SmithingOptions = SmithingOptions(enabled = true),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): SmithingUpgradeResult {
        if (!options.enabled || abort.asBoolean || senses.isCombatTagged) return SmithingUpgradeResult()
        if (!isSupported(agent.body.level)) return SmithingUpgradeResult()
        val plan = planNextUpgrade(agent.body.player, options) ?: return SmithingUpgradeResult()
        val prepared = GearStationSupport.prepareTargetInInventory(agent, plan.targetSlot)
            ?: return SmithingUpgradeResult()
        if (prepared.second != null) waitTicks(2)
        val menu = openSmithingTable(agent, center, options)
        return try {
            if (menu == null) {
                SmithingUpgradeResult()
            } else {
                executeInSmithingMenu(agent, menu, plan.copy(targetSlot = prepared.first), abort)
            }
        } finally {
            prepared.second?.let { equipSlot ->
                waitTicks(4)
                GearStationSupport.restoreArmorSlot(agent, prepared.first, equipSlot)
            }
        }
    }

    private suspend fun executeInSmithingMenu(
        agent: Agent,
        menu: SmithingMenu,
        plan: SmithingPlan,
        abort: BooleanSupplier,
    ): SmithingUpgradeResult {
        agent.standStill()
        var upgraded = 0
        val ids = ArrayList<String>()
        try {
            waitTicks(2)
            val tplSlot = GearStationSupport.menuSlotFor(menu, plan.templateSlot) ?: return SmithingUpgradeResult()
            val baseSlot = GearStationSupport.menuSlotFor(menu, plan.targetSlot) ?: return SmithingUpgradeResult()
            val addSlot = GearStationSupport.menuSlotFor(menu, plan.ingotSlot) ?: return SmithingUpgradeResult()
            GearStationSupport.placeIntoSlot(agent, menu, tplSlot, SmithingMenu.TEMPLATE_SLOT)
            waitTicks(2)
            GearStationSupport.placeIntoSlot(agent, menu, baseSlot, SmithingMenu.BASE_SLOT)
            waitTicks(2)
            GearStationSupport.placeIntoSlot(agent, menu, addSlot, SmithingMenu.ADDITIONAL_SLOT)
            tickConditional(12) {
                abort.asBoolean || menu.slots.getOrNull(SmithingMenu.RESULT_SLOT)?.item?.isEmpty == false
            }
            val result = menu.slots.getOrNull(SmithingMenu.RESULT_SLOT)?.item
            if (!abort.asBoolean && !menu.hasRecipeError && result != null && !result.isEmpty) {
                val outId = result.item.id
                agent.body.clickContainer(SmithingMenu.RESULT_SLOT, 0, ContainerInput.QUICK_MOVE)
                waitTicks(3)
                if (menu.slots.getOrNull(SmithingMenu.RESULT_SLOT)?.item?.isEmpty == true) {
                    upgraded++
                    ids += outId
                }
            }
        } finally {
            GearStationSupport.returnLeftoverInput(agent, menu, SmithingMenu.TEMPLATE_SLOT)
            GearStationSupport.returnLeftoverInput(agent, menu, SmithingMenu.BASE_SLOT)
            GearStationSupport.returnLeftoverInput(agent, menu, SmithingMenu.ADDITIONAL_SLOT)
            agent.clearCarried(menu)
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return SmithingUpgradeResult(upgraded, ids)
    }

    private suspend fun openSmithingTable(agent: Agent, center: BlockPos, options: SmithingOptions): SmithingMenu? {
        val near = findNearbySmithingTables(agent.body.level, center, options.range).firstOrNull()
        if (near != null) {
            if (agent.body.containerMenu is SmithingMenu) return agent.body.containerMenu as? SmithingMenu
            if (agent.body.containerMenu != null) agent.body.closeContainer()
            val opened = agent.useBlock(near) { agent.body.containerMenu is SmithingMenu }
            return if (opened) agent.body.containerMenu as? SmithingMenu else null
        }
        return agent.openStation(SMITHING_TABLE_BLOCK, SMITHING_TABLE_ITEM) { it is SmithingMenu } as? SmithingMenu
    }
}
