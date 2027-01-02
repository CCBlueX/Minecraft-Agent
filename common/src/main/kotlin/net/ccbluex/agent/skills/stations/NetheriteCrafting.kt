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
        agent.craftTimes(Items.GOLD_INGOT, ingots * 4 - inventory.countItem(Items.GOLD_INGOT))
        var made = if (abort.asBoolean) 0 else agent.craftTimes(NETHERITE_INGOT, ingots)
        while (!abort.asBoolean && canDuplicateTemplate(inventory)) {
            val before = inventory.countItem(NETHERITE_UPGRADE_TEMPLATE)
            agent.craftTimes(NETHERITE_UPGRADE_TEMPLATE, 1)
            val gained = inventory.countItem(NETHERITE_UPGRADE_TEMPLATE) - before
            if (gained <= 0) break
            made += gained
        }
        return made
    }

    private fun craftableIngots(inventory: Inventory): Int {
        val gold = inventory.countItem(Items.GOLD_INGOT) + inventory.countItem(GOLD_NUGGET) / 9
        val missing = targetIngots - inventory.countItem(NETHERITE_INGOT)
        return minOf(missing, inventory.countItem(NETHERITE_SCRAP) / 4, gold / 4).coerceAtLeast(0)
    }

    private fun canDuplicateTemplate(inventory: Inventory): Boolean =
        inventory.countItem(NETHERITE_UPGRADE_TEMPLATE) in 1 until targetTemplates &&
            inventory.countItem(Items.DIAMOND) >= 7 && inventory.countItem(NETHERRACK) > 0

    private companion object {
        private val GOLD_NUGGET = Item.of("gold_nugget")
        private val NETHERITE_SCRAP = Item.of("netherite_scrap")
        private val NETHERRACK = Item.of("netherrack")
    }
}
