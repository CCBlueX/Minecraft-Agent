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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Configuration for autonomous Netherite ingot crafting and Netherite upgrade template duplication.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class NetheriteCraftOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val targetTemplates: Int = 2,
    public val targetIngots: Int = 4,
    public val preserveLastTemplate: Boolean = true,
    public val retryCooldownTicks: Int = 40,
) {
    public companion object {
        @JvmField
        public val DISABLED: NetheriteCraftOptions = NetheriteCraftOptions(enabled = false)
    }
}

/**
 * Summary of one autonomous Netherite supply self-crafting pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class NetheriteCraftResult @JvmOverloads constructor(
    public val ingotsCrafted: Int = 0,
    public val templatesDuplicated: Int = 0,
    public val goldIngotsCrafted: Int = 0,
) {
    /**
     * Whether any Netherite ingot or upgrade template was crafted.
     */
    public val didCraft: Boolean
        get() = ingotsCrafted > 0 || templatesDuplicated > 0
}

/**
 * Self-sustaining Netherite supply crafting: crafts `netherite_ingot` from 4 `netherite_scrap` + 4 `gold_ingot`
 * (converting gold nuggets first when available) and duplicates `netherite_upgrade_smithing_template` (`1 -> 2` using
 * 7 diamonds + 1 netherrack) so once a bot acquires a single seed template it never pays `/ah` premiums for templates
 * again.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object NetheriteCrafting {

    @JvmField
    public val ANCIENT_DEBRIS: Item = Item.of("ancient_debris")

    @JvmField
    public val NETHERITE_SCRAP: Item = Item.of("netherite_scrap")

    @JvmField
    public val NETHERRACK: Item = Item.of("netherrack")

    private const val SCRAP_PER_INGOT = 4
    private const val GOLD_PER_INGOT = 4
    private const val NUGGETS_PER_GOLD = 9
    private const val DIAMONDS_PER_TEMPLATE_DUP = 7

    /**
     * Whether [level]'s game version supports Netherite crafting (false on 1.8.8).
     */
    @JvmStatic
    public fun isSupported(level: Level): Boolean = level.mechanics != Mechanics.V1_8

    /**
     * Whether [player] holds enough scrap and gold (including gold nuggets) to craft at least one `netherite_ingot`
     * below [options.targetIngots].
     */
    @JvmStatic
    @JvmOverloads
    public fun canCraftNetheriteIngot(
        player: Player,
        options: NetheriteCraftOptions = NetheriteCraftOptions(enabled = true),
    ): Boolean {
        if (!options.enabled) return false
        val inv = player.inventory
        if (inv.countItem(SmithingUpgrade.NETHERITE_INGOT) >= options.targetIngots.coerceAtLeast(1)) return false
        if (inv.countItem(NETHERITE_SCRAP) < SCRAP_PER_INGOT) return false
        val totalGold = inv.countItem(Items.GOLD_INGOT) + (inv.countItem(KitCrafting.GOLD_NUGGET) / NUGGETS_PER_GOLD)
        return totalGold >= GOLD_PER_INGOT
    }

    /**
     * Whether [player] owns at least one seed `netherite_upgrade_smithing_template` and enough diamonds + netherrack
     * to duplicate it (`1 -> 2`) up to [options.targetTemplates].
     */
    @JvmStatic
    @JvmOverloads
    public fun canDuplicateTemplate(
        player: Player,
        options: NetheriteCraftOptions = NetheriteCraftOptions(enabled = true),
    ): Boolean {
        if (!options.enabled) return false
        val inv = player.inventory
        val templates = inv.countItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE)
        val goal = options.targetTemplates.coerceAtLeast(2)
        return templates in 1 until goal &&
            inv.countItem(Items.DIAMOND) >= DIAMONDS_PER_TEMPLATE_DUP &&
            inv.countItem(NETHERRACK) >= 1
    }

    /**
     * Whether [player] can run either Netherite ingot crafting or upgrade template duplication right now on [level].
     */
    @JvmStatic
    @JvmOverloads
    public fun canCraftSupplies(
        player: Player,
        level: Level,
        options: NetheriteCraftOptions = NetheriteCraftOptions(enabled = true),
    ): Boolean = isSupported(level) &&
        (canCraftNetheriteIngot(player, options) || canDuplicateTemplate(player, options))

    /**
     * Crafts `netherite_ingot`s from scrap + gold and duplicates `netherite_upgrade_smithing_template` (`1 -> 2`) via
     * a nearby or carried crafting table without consuming the player's last seed template.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun craftNetheriteSupplies(
        agent: Agent,
        options: NetheriteCraftOptions = NetheriteCraftOptions(enabled = true),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): NetheriteCraftResult {
        if (!options.enabled || abort.asBoolean || !isSupported(agent.body.level)) return NetheriteCraftResult()
        val inv = agent.body.player.inventory
        val (goldMade, ingotsMade) = craftIngots(agent, inv, options, abort)
        val templatesDuplicated = if (!abort.asBoolean) duplicateTemplates(agent, inv, options) else 0
        return NetheriteCraftResult(
            ingotsCrafted = ingotsMade,
            templatesDuplicated = templatesDuplicated,
            goldIngotsCrafted = goldMade,
        )
    }

    private suspend fun craftIngots(
        agent: Agent,
        inv: Inventory,
        options: NetheriteCraftOptions,
        abort: BooleanSupplier,
    ): Pair<Int, Int> {
        val target = options.targetIngots.coerceAtLeast(1)
        val missing = (target - inv.countItem(SmithingUpgrade.NETHERITE_INGOT)).coerceAtLeast(0)
        val byScrap = inv.countItem(NETHERITE_SCRAP) / SCRAP_PER_INGOT
        val maxWanted = minOf(missing, byScrap)
        if (maxWanted <= 0) return 0 to 0

        var goldMade = 0
        val goldNeeded = (maxWanted * GOLD_PER_INGOT - inv.countItem(Items.GOLD_INGOT)).coerceAtLeast(0)
        if (goldNeeded > 0 && !abort.asBoolean) {
            val craftableGold = minOf(goldNeeded, inv.countItem(KitCrafting.GOLD_NUGGET) / NUGGETS_PER_GOLD)
            val goldRecipe = GridRecipes.of(Items.GOLD_INGOT).firstOrNull()
            if (craftableGold > 0 && goldRecipe != null) {
                goldMade = agent.craft(goldRecipe, craftableGold)
                if (goldMade > 0) waitTicks(4)
            }
        }
        if (abort.asBoolean) return goldMade to 0
        val batches = minOf(
            maxWanted,
            inv.countItem(NETHERITE_SCRAP) / SCRAP_PER_INGOT,
            inv.countItem(Items.GOLD_INGOT) / GOLD_PER_INGOT,
        )
        val ingotRecipe = GridRecipes.of(SmithingUpgrade.NETHERITE_INGOT).firstOrNull() ?: return goldMade to 0
        if (batches <= 0) return goldMade to 0
        val crafted = agent.craft(ingotRecipe, batches)
        if (crafted > 0) waitTicks(4)
        return goldMade to crafted
    }

    private suspend fun duplicateTemplates(
        agent: Agent,
        inv: Inventory,
        options: NetheriteCraftOptions,
    ): Int {
        val goal = options.targetTemplates.coerceAtLeast(2)
        val dupRecipe = GridRecipes.of(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE).firstOrNull() ?: return 0
        var gained = 0
        while (inv.countItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE) in 1 until goal) {
            if (inv.countItem(Items.DIAMOND) < DIAMONDS_PER_TEMPLATE_DUP || inv.countItem(NETHERRACK) < 1) break
            val before = inv.countItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE)
            val batches = agent.craft(dupRecipe, 1)
            if (batches <= 0) break
            waitTicks(4)
            val delta = (inv.countItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE) - before).coerceAtLeast(0)
            if (delta <= 0) break
            gained += delta
        }
        return gained
    }
}
