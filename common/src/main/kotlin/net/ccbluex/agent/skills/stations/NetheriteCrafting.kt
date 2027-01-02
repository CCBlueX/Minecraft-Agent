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

package net.ccbluex.agent.skills.stations

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.countCraftable
import net.ccbluex.agent.skills.craft.craftUpTo
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Crafts netherite ingots from scrap and gold until it carries [targetIngots], and duplicates its upgrade template
 * until it carries [targetTemplates].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class NetheriteCrafting @JvmOverloads constructor(
    private val targetTemplates: Int = 2,
    private val targetIngots: Int = 4,
) : Station {
    override val name: String = "NetheriteCrafting"

    override fun canUse(agent: Agent, center: BlockPos): Boolean {
        val inventory = agent.body.player.inventory
        return agent.body.level.mechanics != Mechanics.V1_8 &&
            (craftableIngots(inventory) > 0 || canDuplicateTemplate(inventory))
    }

    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        if (abort.asBoolean || !canUse(agent, center)) return 0
        val inventory = agent.body.player.inventory
        val ingots = craftableIngots(inventory)
        agent.craftUpTo(Items.GOLD_INGOT, ingots * perIngot(Items.GOLD_INGOT), abort)
        var made = agent.craftUpTo(Items.NETHERITE_INGOT, inventory.countItem(Items.NETHERITE_INGOT) + ingots, abort)
        while (!abort.asBoolean && canDuplicateTemplate(inventory)) {
            val gained = agent.craftUpTo(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, targetTemplates, abort)
            if (gained <= 0) break
            made += gained
        }
        return made
    }

    private fun craftableIngots(inventory: Inventory): Int = minOf(
        targetIngots - inventory.countItem(Items.NETHERITE_INGOT),
        inventory.countItem(Items.NETHERITE_SCRAP) / perIngot(Items.NETHERITE_SCRAP),
        inventory.countCraftable(Items.GOLD_INGOT) / perIngot(Items.GOLD_INGOT),
    ).coerceAtLeast(0)

    private fun perIngot(item: Item): Int = GridRecipes.of(Items.NETHERITE_INGOT).first().amountOf(item)

    private fun canDuplicateTemplate(inventory: Inventory): Boolean =
        inventory.countItem(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) in 1 until targetTemplates &&
            GridRecipes.of(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE).any { it.timesFrom(inventory.stacks) > 0 }
}
