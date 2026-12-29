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
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import kotlin.math.ceil

/**
 * Summary of one autonomous combat-supply crafting pass from farmed and harvested SMP materials.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class CraftSupplyResult @JvmOverloads constructor(
    public val rocketsCrafted: Int = 0,
    public val goldenApplesCrafted: Int = 0,
    public val goldIngotsCrafted: Int = 0,
    public val paperCrafted: Int = 0,
    public val blazePowderCrafted: Int = 0,
) {
    /**
     * Total primary combat consumables crafted (firework rockets + golden apples + blaze powder).
     */
    public val totalSuppliesCrafted: Int
        get() = rocketsCrafted + goldenApplesCrafted + blazePowderCrafted

    /**
     * Whether any combat supply or intermediate ingredient was crafted.
     */
    public val didCraft: Boolean
        get() = totalSuppliesCrafted > 0 || goldIngotsCrafted > 0 || paperCrafted > 0
}

/**
 * Self-sustaining SMP combat-supply crafting: fabricates firework rockets from sugar cane/paper + gunpowder, gold
 * ingots from Nether gold nuggets, golden apples from apples + gold ingots, and blaze powder from hunted blaze rods
 * before spending currency on `/shop` or `/ah`.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object KitCrafting {

    @JvmField
    public val GUNPOWDER: Item = Item.of("gunpowder")

    @JvmField
    public val APPLE: Item = Item.of("apple")

    @JvmField
    public val GOLD_NUGGET: Item = Item.of("gold_nugget")

    @JvmField
    public val BLAZE_POWDER: Item = Item.of("blaze_powder")

    private const val ROCKETS_PER_CRAFT = 3
    private const val PAPER_PER_CRAFT = 3
    private const val NUGGETS_PER_INGOT = 9
    private const val INGOTS_PER_APPLE = 8
    private const val POWDER_PER_ROD = 2

    /**
     * Whether [player] has a combat-supply deficit under [kitOptions] that can be crafted directly from carried
     * farm, grinder or Nether materials.
     */
    @JvmStatic
    @JvmOverloads
    public fun canCraftCombatSupplies(player: Player, kitOptions: KitRenewalOptions = KitRenewalOptions()): Boolean {
        if (!kitOptions.enabled) return false
        val inv = player.inventory
        val t = kitOptions.thresholds
        val missingRockets = (t.minFireworkRockets - inv.countItem(Items.FIREWORK_ROCKET)).coerceAtLeast(0)
        if (missingRockets > 0 && canCraftRockets(inv)) return true
        val gapples = inv.countItem(Items.GOLDEN_APPLE) + inv.countItem(Items.ENCHANTED_GOLDEN_APPLE)
        val missingGapples = (t.minGoldenApples - gapples).coerceAtLeast(0)
        return missingGapples > 0 && canCraftGoldenApples(inv)
    }

    /**
     * Crafts missing firework rockets and golden apples from carried sugar cane/paper, gunpowder, apples and Nether
     * gold nuggets/ingots before hitting market menus.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun craftCombatSupplies(
        agent: Agent,
        kitOptions: KitRenewalOptions = KitRenewalOptions(),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): CraftSupplyResult {
        if (!kitOptions.enabled || abort.asBoolean) return CraftSupplyResult()
        val inv = agent.body.player.inventory
        val t = kitOptions.thresholds
        var paperMade = 0
        var rocketsMade = 0
        var ingotsMade = 0
        var applesMade = 0

        val missingRockets = (t.minFireworkRockets - inv.countItem(Items.FIREWORK_ROCKET)).coerceAtLeast(0)
        if (missingRockets > 0 && !abort.asBoolean) {
            val (paper, rockets) = craftRockets(agent, missingRockets, abort)
            paperMade += paper
            rocketsMade += rockets
        }

        val currentGapples = inv.countItem(Items.GOLDEN_APPLE) + inv.countItem(Items.ENCHANTED_GOLDEN_APPLE)
        val missingGapples = (t.minGoldenApples - currentGapples).coerceAtLeast(0)
        if (missingGapples > 0 && !abort.asBoolean) {
            val (ingots, apples) = craftGoldenApples(agent, missingGapples, abort)
            ingotsMade += ingots
            applesMade += apples
        }

        return CraftSupplyResult(
            rocketsCrafted = rocketsMade,
            goldenApplesCrafted = applesMade,
            goldIngotsCrafted = ingotsMade,
            paperCrafted = paperMade,
        )
    }

    /**
     * Crafts up to [minPowder] blaze powder from carried [Items.BLAZE_ROD]s for potion brewing fuel or Strength
     * reagents; returns how many blaze powder items were crafted.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun craftBlazePowder(
        agent: Agent,
        minPowder: Int = 2,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (abort.asBoolean) return 0
        val inv = agent.body.player.inventory
        val missing = (minPowder - inv.countItem(BLAZE_POWDER)).coerceAtLeast(0)
        if (missing <= 0) return 0
        val rods = inv.countItem(Items.BLAZE_ROD)
        if (rods <= 0) return 0
        val batches = minOf(rods, ceil(missing.toDouble() / POWDER_PER_ROD).toInt())
        val recipe = GridRecipes.of(BLAZE_POWDER).firstOrNull() ?: return 0
        return agent.craft(recipe, batches) * POWDER_PER_ROD
    }

    private suspend fun craftRockets(agent: Agent, missingRockets: Int, abort: BooleanSupplier): Pair<Int, Int> {
        val inv = agent.body.player.inventory
        val gunpowder = inv.countItem(GUNPOWDER)
        if (gunpowder <= 0) return 0 to 0
        val batchesWanted = minOf(gunpowder, ceil(missingRockets.toDouble() / ROCKETS_PER_CRAFT).toInt())
        var paperMade = 0
        val missingPaper = (batchesWanted - inv.countItem(Items.PAPER)).coerceAtLeast(0)
        if (missingPaper > 0 && !abort.asBoolean) {
            val caneBatches = minOf(
                inv.countItem(Items.SUGAR_CANE) / 3,
                ceil(missingPaper.toDouble() / PAPER_PER_CRAFT).toInt(),
            )
            val paperRecipe = GridRecipes.of(Items.PAPER).firstOrNull()
            if (caneBatches > 0 && paperRecipe != null) {
                paperMade = agent.craft(paperRecipe, caneBatches) * PAPER_PER_CRAFT
                if (paperMade > 0) waitTicks(4)
            }
        }
        if (abort.asBoolean) return paperMade to 0
        val actualBatches = minOf(batchesWanted, inv.countItem(Items.PAPER), inv.countItem(GUNPOWDER))
        val rocketRecipe = GridRecipes.of(Items.FIREWORK_ROCKET).firstOrNull() ?: return paperMade to 0
        if (actualBatches <= 0) return paperMade to 0
        val rockets = agent.craft(rocketRecipe, actualBatches) * ROCKETS_PER_CRAFT
        return paperMade to rockets
    }

    private suspend fun craftGoldenApples(agent: Agent, missingGapples: Int, abort: BooleanSupplier): Pair<Int, Int> {
        val inv = agent.body.player.inventory
        val apples = inv.countItem(APPLE)
        if (apples <= 0) return 0 to 0
        val targetGapples = minOf(missingGapples, apples)
        var ingotsMade = 0
        val neededIngots = (targetGapples * INGOTS_PER_APPLE - inv.countItem(Items.GOLD_INGOT)).coerceAtLeast(0)
        if (neededIngots > 0 && !abort.asBoolean) {
            val craftableIngots = minOf(neededIngots, inv.countItem(GOLD_NUGGET) / NUGGETS_PER_INGOT)
            val ingotRecipe = GridRecipes.of(Items.GOLD_INGOT).firstOrNull()
            if (craftableIngots > 0 && ingotRecipe != null) {
                ingotsMade = agent.craft(ingotRecipe, craftableIngots)
                if (ingotsMade > 0) waitTicks(4)
            }
        }
        if (abort.asBoolean) return ingotsMade to 0
        val craftableApples = minOf(
            targetGapples,
            inv.countItem(APPLE),
            inv.countItem(Items.GOLD_INGOT) / INGOTS_PER_APPLE,
        )
        val gappleRecipe = GridRecipes.of(Items.GOLDEN_APPLE).firstOrNull() ?: return ingotsMade to 0
        if (craftableApples <= 0) return ingotsMade to 0
        val crafted = agent.craft(gappleRecipe, craftableApples)
        return ingotsMade to crafted
    }

    private fun canCraftRockets(inv: Inventory): Boolean {
        if (inv.countItem(GUNPOWDER) <= 0) return false
        return inv.countItem(Items.PAPER) > 0 || inv.countItem(Items.SUGAR_CANE) >= 3
    }

    private fun canCraftGoldenApples(inv: Inventory): Boolean {
        if (inv.countItem(APPLE) <= 0) return false
        val effectiveGold = inv.countItem(Items.GOLD_INGOT) + (inv.countItem(GOLD_NUGGET) / NUGGETS_PER_INGOT)
        return effectiveGold >= INGOTS_PER_APPLE
    }
}
