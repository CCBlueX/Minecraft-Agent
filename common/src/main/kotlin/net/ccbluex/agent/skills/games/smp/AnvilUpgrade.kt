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
import net.ccbluex.agent.world.AnvilMenu
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Autonomous SMP anvil operator: applies villager/looted enchanted books (Mending, Protection, Unbreaking, Looting,
 * Sharpness, Efficiency) onto worn armor and weapons, and combines or material-repairs worn gear using XP levels
 * instead of replacing expensive sets on `/ah`.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object AnvilUpgrade {

    @JvmField
    public val ANVIL_BLOCKS: Set<Block> = setOf(
        Block.of("anvil"),
        Block.of("chipped_anvil"),
        Block.of("damaged_anvil"),
    )

    @JvmField
    public val ANVIL_ITEM: Item = Item.of("anvil")

    private val ARMOR_ENCHANTS: Set<String> = setOf(
        "minecraft:protection",
        "minecraft:fire_protection",
        "minecraft:blast_protection",
        "minecraft:projectile_protection",
        "minecraft:thorns",
    )

    private val BOOTS_ENCHANTS: Set<String> = setOf(
        "minecraft:feather_falling",
        "minecraft:depth_strider",
        "minecraft:soul_speed",
    )

    private val SWORD_ENCHANTS: Set<String> = setOf(
        "minecraft:sharpness",
        "minecraft:smite",
        "minecraft:looting",
        "minecraft:fire_aspect",
        "minecraft:knockback",
        "minecraft:sweeping_edge",
    )

    private val TOOL_ENCHANTS: Set<String> = setOf(
        "minecraft:efficiency",
        "minecraft:fortune",
        "minecraft:silk_touch",
    )

    private val UNIVERSAL_ENCHANTS: Set<String> = setOf(
        "minecraft:mending",
        "minecraft:unbreaking",
    )

    private val MAX_ENCHANT_LEVELS: Map<String, Int> = mapOf(
        "minecraft:protection" to 4,
        "minecraft:fire_protection" to 4,
        "minecraft:blast_protection" to 4,
        "minecraft:projectile_protection" to 4,
        "minecraft:thorns" to 3,
        "minecraft:feather_falling" to 4,
        "minecraft:depth_strider" to 3,
        "minecraft:soul_speed" to 3,
        "minecraft:sharpness" to 5,
        "minecraft:smite" to 5,
        "minecraft:looting" to 3,
        "minecraft:fire_aspect" to 2,
        "minecraft:knockback" to 2,
        "minecraft:sweeping_edge" to 3,
        "minecraft:efficiency" to 5,
        "minecraft:fortune" to 3,
        "minecraft:unbreaking" to 3,
        "minecraft:power" to 5,
    )

    private const val INPUT_SLOT = 0
    private const val SACRIFICE_SLOT = 1
    private const val RESULT_SLOT = 2

    /**
     * Locates anvil blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbyAnvils(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> =
        GearStationSupport.findNearbyBlocks(level, center, range, ANVIL_BLOCKS)

    /**
     * Maximum vanilla anvil tier for [enchantment], or 1 when single-level (such as Mending or Silk Touch).
     */
    @JvmStatic
    public fun maxLevelOf(enchantment: Enchantment): Int = MAX_ENCHANT_LEVELS[enchantment.id] ?: 1

    /**
     * Whether [enchantment] from an enchanted book can meaningfully apply to [gear].
     */
    @JvmStatic
    public fun isBookCompatibleWith(gear: ItemStack, enchantment: Enchantment): Boolean {
        if (gear.isEmpty || !gear.isDamageableItem) return false
        val id = enchantment.id
        return when {
            id in UNIVERSAL_ENCHANTS -> true
            id in ARMOR_ENCHANTS -> GearScore.armorSlot(gear) != null
            id in BOOTS_ENCHANTS -> GearScore.armorSlot(gear) == EquipmentSlot.FEET
            id in SWORD_ENCHANTS -> gear.item.id.endsWith("_sword")
            id in TOOL_ENCHANTS -> gear.item.id.endsWith("_pickaxe") || gear.item.id.endsWith("_axe") ||
                gear.item.id.endsWith("_shovel")
            else -> false
        }
    }

    /**
     * Plans the highest-priority anvil operation currently available for [player] under [options], or null when none
     * is actionable or the player has no XP levels.
     */
    @JvmStatic
    @JvmOverloads
    public fun planNextUpgrade(
        player: Player,
        options: AnvilOptions = AnvilOptions(enabled = true),
    ): AnvilPlan? {
        if (!options.enabled) return null
        if (!player.isCreative && player.experienceLevel <= 0) return null
        val inv = player.inventory
        planBookCombine(inv)?.let { return it }
        planBookApplication(inv)?.let { return it }
        planGearRepair(inv, options.repairDurabilityThreshold)?.let { return it }
        return null
    }

    /**
     * Whether [player] has an actionable anvil plan and an accessible anvil nearby or in inventory.
     */
    @JvmStatic
    @JvmOverloads
    public fun canUpgrade(
        player: Player,
        level: Level,
        center: BlockPos = player.blockPosition(),
        options: AnvilOptions = AnvilOptions(enabled = true),
    ): Boolean {
        if (planNextUpgrade(player, options) == null) return false
        return player.inventory.countItem(ANVIL_ITEM) > 0 || findNearbyAnvils(level, center, options.range).isNotEmpty()
    }

    /**
     * Executes the next planned anvil book-merge, book-enchant or gear-repair operation, temporarily unequipping and
     * re-equipping worn armor cleanly around the anvil session.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun upgradeAtAnvil(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        options: AnvilOptions = AnvilOptions(enabled = true),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): AnvilUpgradeResult {
        if (!options.enabled || abort.asBoolean || senses.isCombatTagged) return AnvilUpgradeResult()
        val plan = planNextUpgrade(agent.body.player, options) ?: return AnvilUpgradeResult()
        val prepared = GearStationSupport.prepareTargetInInventory(agent, plan.targetSlot)
            ?: return AnvilUpgradeResult()
        if (prepared.second != null) waitTicks(2)
        val menu = openAnvil(agent, center, options)
        return try {
            if (menu == null) {
                AnvilUpgradeResult()
            } else {
                executeInAnvilMenu(agent, menu, plan.copy(targetSlot = prepared.first), options, abort)
            }
        } finally {
            prepared.second?.let { equipSlot ->
                waitTicks(4)
                GearStationSupport.restoreArmorSlot(agent, prepared.first, equipSlot)
            }
        }
    }

    private suspend fun executeInAnvilMenu(
        agent: Agent,
        menu: AnvilMenu,
        plan: AnvilPlan,
        options: AnvilOptions,
        abort: BooleanSupplier,
    ): AnvilUpgradeResult {
        agent.standStill()
        var books = 0
        var repaired = 0
        var merged = 0
        var spent = 0
        try {
            waitTicks(2)
            val targetMenuSlot = GearStationSupport.menuSlotFor(menu, plan.targetSlot) ?: return AnvilUpgradeResult()
            val sacMenuSlot = GearStationSupport.menuSlotFor(menu, plan.sacrificeSlot) ?: return AnvilUpgradeResult()
            GearStationSupport.placeIntoSlot(agent, menu, targetMenuSlot, INPUT_SLOT)
            waitTicks(2)
            GearStationSupport.placeIntoSlot(agent, menu, sacMenuSlot, SACRIFICE_SLOT)
            val player = agent.body.player
            tickConditional(12) {
                abort.asBoolean ||
                    (menu.slots.getOrNull(RESULT_SLOT)?.item?.isEmpty == false && (player.isCreative || menu.cost > 0))
            }
            val cost = menu.cost
            val affordable = player.isCreative || (cost in 1..options.maxLevelCost && player.experienceLevel >= cost)
            val output = menu.slots.getOrNull(RESULT_SLOT)?.item
            if (!abort.asBoolean && affordable && output != null && !output.isEmpty) {
                val levelsBefore = player.experienceLevel
                agent.body.clickContainer(RESULT_SLOT, 0, ContainerInput.QUICK_MOVE)
                waitTicks(3)
                if (menu.slots.getOrNull(RESULT_SLOT)?.item?.isEmpty == true) {
                    when (plan.kind) {
                        AnvilActionKind.APPLY_BOOK -> books++
                        AnvilActionKind.COMBINE_BOOKS -> merged++
                        AnvilActionKind.COMBINE_GEAR, AnvilActionKind.REPAIR_MATERIAL -> repaired++
                    }
                    spent = (levelsBefore - player.experienceLevel).coerceAtLeast(cost.coerceAtLeast(0))
                }
            }
        } finally {
            GearStationSupport.returnLeftoverInput(agent, menu, INPUT_SLOT)
            GearStationSupport.returnLeftoverInput(agent, menu, SACRIFICE_SLOT)
            agent.clearCarried(menu)
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return AnvilUpgradeResult(
            booksApplied = books,
            itemsRepaired = repaired,
            levelsSpent = spent,
            booksMerged = merged,
        )
    }

    private suspend fun openAnvil(agent: Agent, center: BlockPos, options: AnvilOptions): AnvilMenu? {
        val near = findNearbyAnvils(agent.body.level, center, options.range).firstOrNull()
        if (near != null) {
            if (agent.body.containerMenu is AnvilMenu) return agent.body.containerMenu as? AnvilMenu
            if (agent.body.containerMenu != null) agent.body.closeContainer()
            val opened = agent.useBlock(near) { agent.body.containerMenu is AnvilMenu }
            return if (opened) agent.body.containerMenu as? AnvilMenu else null
        }
        return agent.openStation(ANVIL_BLOCKS.first(), ANVIL_ITEM) { it is AnvilMenu } as? AnvilMenu
    }

    private fun planBookCombine(inv: Inventory): AnvilPlan? {
        val books = (0 until Inventory.INVENTORY_SIZE)
            .map { it to inv.getItem(it) }
            .filter { (_, stack) -> stack.`is`(VillagerHall.ENCHANTED_BOOK) && stack.storedEnchantments.isNotEmpty() }
        for (i in books.indices) {
            val (slotA, bookA) = books[i]
            for (j in i + 1 until books.size) {
                val (slotB, bookB) = books[j]
                val shared = bookA.storedEnchantments.entries.firstOrNull { (ench, lvl) ->
                    bookB.storedEnchantments[ench] == lvl && lvl < maxLevelOf(ench)
                } ?: continue
                return AnvilPlan(AnvilActionKind.COMBINE_BOOKS, slotA, slotB, shared.key.id)
            }
        }
        return null
    }

    private fun planBookApplication(inv: Inventory): AnvilPlan? {
        val books = (0 until Inventory.INVENTORY_SIZE)
            .map { it to inv.getItem(it) }
            .filter { (_, stack) -> stack.`is`(VillagerHall.ENCHANTED_BOOK) && stack.storedEnchantments.isNotEmpty() }
        if (books.isEmpty()) return null
        val gearSlots = GearStationSupport.orderedGearSlots()
        for ((bookSlot, book) in books) {
            for ((ench, bookLevel) in book.storedEnchantments) {
                val targetSlot = gearSlots.firstOrNull { slot ->
                    if (slot == bookSlot) return@firstOrNull false
                    val gear = inv.getItem(slot)
                    isBookCompatibleWith(gear, ench) && gear.getEnchantmentLevel(ench) < bookLevel
                } ?: continue
                return AnvilPlan(AnvilActionKind.APPLY_BOOK, targetSlot, bookSlot, ench.id)
            }
        }
        return null
    }

    private fun planGearRepair(inv: Inventory, threshold: Double): AnvilPlan? =
        GearStationSupport.orderedGearSlots().firstNotNullOfOrNull { repairPlanForSlot(inv, it, threshold) }

    private fun repairPlanForSlot(inv: Inventory, slot: Int, threshold: Double): AnvilPlan? {
        val gear = inv.getItem(slot)
        if (gear.isEmpty || !gear.isDamageableItem || KitRenewal.durabilityRatio(gear) >= threshold) return null
        val dup = (0 until Inventory.INVENTORY_SIZE).firstOrNull { other ->
            other != slot && inv.getItem(other).`is`(gear.item)
        }
        if (dup != null) return AnvilPlan(AnvilActionKind.COMBINE_GEAR, slot, dup)
        val mat = repairMaterialFor(gear.item) ?: return null
        val matSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inv.getItem(it).`is`(mat) } ?: return null
        return AnvilPlan(AnvilActionKind.REPAIR_MATERIAL, slot, matSlot)
    }

    private fun repairMaterialFor(item: Item): Item? = when {
        item.id.startsWith("minecraft:diamond_") -> Items.DIAMOND
        item.id.startsWith("minecraft:iron_") -> Items.IRON_INGOT
        item.id.startsWith("minecraft:netherite_") -> SmithingUpgrade.NETHERITE_INGOT
        else -> null
    }
}
