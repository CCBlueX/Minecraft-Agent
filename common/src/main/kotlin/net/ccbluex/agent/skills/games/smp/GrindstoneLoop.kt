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
import net.ccbluex.agent.world.GrindstoneMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BooleanSupplier

/**
 * Configuration for autonomous SMP Grindstone XP recycling and trash-enchantment stripping.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GrindstoneOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val range: Double = 16.0,
    public val retryCooldownTicks: Int = 40,
    public val keepNetherite: Boolean = true,
    public val keepDiamondMaxTier: Boolean = true,
    public val minDisenchantableSlots: Int = 1,
    public val maxItemsPerPass: Int = 8,
) {
    public companion object {
        @JvmField
        public val DISABLED: GrindstoneOptions = GrindstoneOptions(enabled = false)
    }
}

/**
 * One planned grindstone disenchanting item in inventory slot [inventorySlot].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GrindstonePlan(
    public val inventorySlot: Int,
    public val itemId: String,
    public val removableEnchantCount: Int,
)

/**
 * Summary of one autonomous Grindstone disenchanting pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class GrindstoneResult @JvmOverloads constructor(
    public val itemsDisenchanted: Int = 0,
    public val blanksRecovered: Int = 0,
    public val xpLevelsGained: Int = 0,
) {
    /**
     * Whether at least one trash enchanted item was disenchanted.
     */
    public val didDisenchant: Boolean
        get() = itemsDisenchanted > 0
}

/**
 * Autonomous SMP Grindstone operator: disenchants trash mob-grinder drops and low-tier looted gear/books into XP
 * orbs feeding [EnchantingLoop] and [AnvilUpgrade] while recovering clean blanks for re-enchanting and protecting
 * Mending, Silk Touch, Netherite and high-tier diamond keepers. Reports unsupported cleanly on [Mechanics.V1_8].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object GrindstoneLoop {

    @JvmField
    public val GRINDSTONE_BLOCK: Block = Block.of("grindstone")

    @JvmField
    public val GRINDSTONE_ITEM: Item = Item.of("grindstone")

    private val STATION_BLOCKS: Set<Block> = setOf(GRINDSTONE_BLOCK)
    private val ALWAYS_KEEP_ENCHANTS: Set<String> = setOf(
        "minecraft:mending",
        "minecraft:silk_touch",
    )
    private val HIGH_TIER_MIN_LEVELS: Map<String, Int> = mapOf(
        "minecraft:protection" to 4,
        "minecraft:sharpness" to 4,
        "minecraft:efficiency" to 4,
        "minecraft:power" to 4,
        "minecraft:feather_falling" to 4,
        "minecraft:looting" to 3,
        "minecraft:fortune" to 3,
        "minecraft:unbreaking" to 3,
    )

    /**
     * Whether [level]'s game version supports Grindstones (false on 1.8.8).
     */
    @JvmStatic
    public fun isSupported(level: Level): Boolean = level.mechanics != Mechanics.V1_8

    /**
     * Locates grindstone blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbyGrindstones(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> =
        if (!isSupported(level)) {
            emptyList()
        } else {
            GearStationSupport.findNearbyBlocks(level, center, range, STATION_BLOCKS)
        }

    /**
     * Whether [stack] is valuable enchanted gear or a high-tier enchanted book that must never be disenchanted.
     */
    @JvmStatic
    @JvmOverloads
    public fun isKeeperGear(
        stack: ItemStack,
        options: GrindstoneOptions = GrindstoneOptions(enabled = true),
    ): Boolean {
        if (stack.isEmpty) return false
        val id = stack.item.id
        if (options.keepNetherite && id.contains("netherite_")) return true
        val enchants = effectiveEnchantments(stack)
        if (enchants.isEmpty()) return false
        if (enchants.keys.any { it.id in ALWAYS_KEEP_ENCHANTS }) return true
        if (isHighTierKeeperBook(stack, enchants)) return true
        if (options.keepDiamondMaxTier && id.contains("diamond_")) {
            if (enchants.size >= 3 || enchants.any { (e, lvl) -> lvl >= (HIGH_TIER_MIN_LEVELS[e.id] ?: 99) }) {
                return true
            }
        }
        return false
    }

    /**
     * Whether [stack] carries removable non-curse enchantments and is NOT protected by [isKeeperGear].
     */
    @JvmStatic
    @JvmOverloads
    public fun isTrashEnchantedGear(
        stack: ItemStack,
        options: GrindstoneOptions = GrindstoneOptions(enabled = true),
    ): Boolean {
        if (stack.isEmpty || isKeeperGear(stack, options)) return false
        val removable = removableEnchantCount(stack)
        if (removable <= 0) return false
        return stack.isDamageableItem || stack.`is`(VillagerHall.ENCHANTED_BOOK)
    }

    /**
     * Plans all disenchantable trash items currently carried in [player]'s main inventory (`0..35`; worn armor is
     * never touched).
     */
    @JvmStatic
    @JvmOverloads
    public fun planDisenchant(
        player: Player,
        options: GrindstoneOptions = GrindstoneOptions(enabled = true),
    ): List<GrindstonePlan> {
        if (!options.enabled) return emptyList()
        val inv = player.inventory
        val out = ArrayList<GrindstonePlan>()
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = inv.getItem(slot)
            if (!isTrashEnchantedGear(stack, options)) continue
            out += GrindstonePlan(slot, stack.item.id, removableEnchantCount(stack))
        }
        return out
    }

    /**
     * Whether [level] supports grindstones, [player] carries enough trash enchanted items, and a grindstone is
     * reachable or carried.
     */
    @JvmStatic
    @JvmOverloads
    public fun canDisenchant(
        player: Player,
        level: Level,
        center: BlockPos = player.blockPosition(),
        options: GrindstoneOptions = GrindstoneOptions(enabled = true),
    ): Boolean {
        if (!isSupported(level)) return false
        if (planDisenchant(player, options).size < options.minDisenchantableSlots.coerceAtLeast(1)) return false
        return player.inventory.countItem(GRINDSTONE_ITEM) > 0 ||
            findNearbyGrindstones(level, center, options.range).isNotEmpty()
    }

    /**
     * Disenchants up to [GrindstoneOptions.maxItemsPerPass] trash enchanted items at a nearby or carried grindstone
     * to recycle XP levels and recover clean blanks.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun disenchantTrash(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        options: GrindstoneOptions = GrindstoneOptions(enabled = true),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): GrindstoneResult {
        if (!options.enabled || abort.asBoolean || senses.isCombatTagged) return GrindstoneResult()
        if (!isSupported(agent.body.level)) return GrindstoneResult()
        val initialPlans = planDisenchant(agent.body.player, options)
        if (initialPlans.size < options.minDisenchantableSlots.coerceAtLeast(1)) return GrindstoneResult()
        val levelsBefore = agent.body.player.experienceLevel
        val menu = openGrindstone(agent, center, options) ?: return GrindstoneResult()
        val (disenchanted, blanks) = runBatchInMenu(agent, menu, options, abort)
        if (disenchanted > 0 && !abort.asBoolean) waitTicks(6)
        val levelsGained = (agent.body.player.experienceLevel - levelsBefore).coerceAtLeast(0)
        return GrindstoneResult(disenchanted, blanks, levelsGained)
    }

    private suspend fun runBatchInMenu(
        agent: Agent,
        menu: GrindstoneMenu,
        options: GrindstoneOptions,
        abort: BooleanSupplier,
    ): Pair<Int, Int> {
        agent.standStill()
        var disenchanted = 0
        var blanks = 0
        val cap = options.maxItemsPerPass.coerceAtLeast(1)
        try {
            waitTicks(2)
            while (disenchanted < cap && !abort.asBoolean && agent.body.containerMenu === menu) {
                val recoveredBlank = disenchantOne(agent, menu, options, abort) ?: break
                disenchanted++
                if (recoveredBlank) blanks++
            }
        } finally {
            GearStationSupport.returnLeftoverInput(agent, menu, GrindstoneMenu.INPUT_SLOT)
            GearStationSupport.returnLeftoverInput(agent, menu, GrindstoneMenu.ADDITIONAL_SLOT)
            agent.clearCarried(menu)
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return disenchanted to blanks
    }

    private suspend fun disenchantOne(
        agent: Agent,
        menu: GrindstoneMenu,
        options: GrindstoneOptions,
        abort: BooleanSupplier,
    ): Boolean? {
        val next = planDisenchant(agent.body.player, options).firstOrNull() ?: return null
        val srcMenuSlot = GearStationSupport.menuSlotFor(menu, next.inventorySlot) ?: return null
        GearStationSupport.placeIntoSlot(agent, menu, srcMenuSlot, GrindstoneMenu.INPUT_SLOT)
        tickConditional(12) {
            abort.asBoolean || menu.slots.getOrNull(GrindstoneMenu.RESULT_SLOT)?.item?.isEmpty == false
        }
        val result = menu.slots.getOrNull(GrindstoneMenu.RESULT_SLOT)?.item
        if (abort.asBoolean || result == null || result.isEmpty) return null
        val recoveredBlank = result.isDamageableItem || result.`is`(VillagerHall.BOOK)
        agent.body.clickContainer(GrindstoneMenu.RESULT_SLOT, 0, ContainerInput.QUICK_MOVE)
        waitTicks(3)
        val cleared = menu.slots.getOrNull(GrindstoneMenu.RESULT_SLOT)?.item?.isEmpty == true
        return if (cleared) recoveredBlank else null
    }

    private suspend fun openGrindstone(agent: Agent, center: BlockPos, options: GrindstoneOptions): GrindstoneMenu? {
        val near = findNearbyGrindstones(agent.body.level, center, options.range).firstOrNull()
        if (near != null) {
            if (agent.body.containerMenu is GrindstoneMenu) return agent.body.containerMenu as? GrindstoneMenu
            if (agent.body.containerMenu != null) agent.body.closeContainer()
            val opened = agent.useBlock(near) { agent.body.containerMenu is GrindstoneMenu }
            return if (opened) agent.body.containerMenu as? GrindstoneMenu else null
        }
        return agent.openStation(GRINDSTONE_BLOCK, GRINDSTONE_ITEM) { it is GrindstoneMenu } as? GrindstoneMenu
    }

    private fun effectiveEnchantments(stack: ItemStack): Map<Enchantment, Int> =
        if (stack.`is`(VillagerHall.ENCHANTED_BOOK)) stack.storedEnchantments else stack.enchantments

    private fun removableEnchantCount(stack: ItemStack): Int =
        effectiveEnchantments(stack).keys.count { !it.id.contains("curse") }

    private fun isHighTierKeeperBook(stack: ItemStack, enchants: Map<Enchantment, Int>): Boolean {
        if (!stack.`is`(VillagerHall.ENCHANTED_BOOK)) return false
        return enchants.any { (e, lvl) ->
            val minKeeper = HIGH_TIER_MIN_LEVELS[e.id]
            minKeeper != null && lvl >= minKeeper
        }
    }
}
