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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.SmithingMenu
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import java.util.function.BooleanSupplier
import net.ccbluex.agent.world.item.Items

/**
 * Upgrades diamond gear to netherite at a smithing table, and with [keepLastTemplate] leaves the last template for
 * [NetheriteCrafting] to duplicate.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Smithing @JvmOverloads constructor(
    range: Double = 16.0,
    private val keepLastTemplate: Boolean = false,
) : Station {
    override val name: String = "Smithing"

    private val block = StationBlock(
        setOf(Block.of("smithing_table")), range, SmithingMenu.RESULT_SLOT,
    ) { it as? SmithingMenu }

    override fun canUse(agent: Agent, center: BlockPos): Boolean =
        agent.body.level.mechanics != Mechanics.V1_8 && gearSlot(agent.body.player.inventory) != null &&
            block.isAvailable(agent, center)

    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        if (agent.body.level.mechanics == Mechanics.V1_8) return 0
        val inventory = agent.body.player.inventory
        val gearSlot = gearSlot(inventory) ?: return 0
        return agent.withGear(gearSlot) { slot ->
            block.use(agent, center, abort) {
                val template = ItemMatch.of(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE)
                place(inventory.slotOf(template), SmithingMenu.TEMPLATE_SLOT)
                place(slot, SmithingMenu.BASE_SLOT)
                place(inventory.slotOf(ItemMatch.of(Items.NETHERITE_INGOT)), SmithingMenu.ADDITIONAL_SLOT)
                val isReady = await { !item(SmithingMenu.RESULT_SLOT).isEmpty }
                if (isReady && !menu.hasRecipeError && take(SmithingMenu.RESULT_SLOT)) 1 else 0
            }
        }
    }

    private fun gearSlot(inventory: Inventory): Int? {
        val spare = inventory.countItem(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) - if (keepLastTemplate) 1 else 0
        if (spare <= 0 || inventory.countItem(Items.NETHERITE_INGOT) <= 0) return null
        return GEAR_SLOTS.firstOrNull { inventory.getItem(it).item in DIAMOND_TO_NETHERITE }
    }

    internal companion object {
        /**
         * The diamond gear the game has a netherite kind of.
         *
         * @agent claude-opus-5-6
         */
        internal val DIAMOND_TO_NETHERITE: Map<Item, Item> by lazy {
            Item.all().filter { it.id.startsWith("minecraft:diamond_") && it.getDefaultInstance().isDamageableItem }
                .associateWith { Item.of(it.id.replaceFirst("diamond", "netherite")) }
                .filterValues { it.isDefined }
        }
    }
}
