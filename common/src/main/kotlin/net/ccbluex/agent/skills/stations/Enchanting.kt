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
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.EnchantmentMenu
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BooleanSupplier
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

/**
 * Enchants plain diamond and netherite gear at an enchanting table from [minLevel] on, with the most expensive row
 * it can pay first when [preferTopRow].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Enchanting @JvmOverloads constructor(
    range: Double = 16.0,
    private val minLevel: Int = 1,
    private val preferTopRow: Boolean = true,
) : Station {
    override val name: String = "Enchanting"

    private val block = StationBlock(Block.of("enchanting_table"), range, 2) { it as? EnchantmentMenu }

    override fun canUse(agent: Agent, center: BlockPos): Boolean =
        gearSlot(agent.body.player) != null && block.isAvailable(agent, center)

    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        val player = agent.body.player
        val gearSlot = gearSlot(player) ?: return 0
        return agent.withGear(gearSlot) { slot ->
            block.use(agent, center, abort) {
                place(slot, EnchantmentMenu.ITEM_SLOT)
                place(player.inventory.slotOf(ItemMatch.of(Items.LAPIS_LAZULI)), EnchantmentMenu.LAPIS_SLOT)
                await { menu.costs.any { it > 0 } }
                val row = affordableRow(player).takeIf { isOpen }
                if (row != null) press(row)
                val isEnchanted = row != null && await { item(EnchantmentMenu.ITEM_SLOT).enchantments.isNotEmpty() }
                if (isEnchanted) 1 else 0
            }
        }
    }

    private fun StationMenu<EnchantmentMenu>.affordableRow(player: Player): Int? {
        val lapis = item(EnchantmentMenu.LAPIS_SLOT).count
        return (if (preferTopRow) 2 downTo 0 else 0..2).firstOrNull { row ->
            val cost = menu.costs.getOrNull(row) ?: 0
            cost > 0 && (player.isCreative || player.experienceLevel >= cost && lapis > row)
        }
    }

    private fun gearSlot(player: Player): Int? {
        if (!player.isCreative && player.experienceLevel < minLevel.coerceAtLeast(1)) return null
        if (player.inventory.countItem(Items.LAPIS_LAZULI) <= 0) return null
        return GEAR_SLOTS.firstOrNull { isEnchantable(player.inventory.getItem(it)) }
    }

    internal companion object {
        private val GEAR_TAGS = listOf(ItemTags.SWORDS, ItemTags.PICKAXES, ItemTags.AXES)
        private val PRECIOUS = listOf(Items.DIAMOND, Items.NETHERITE_INGOT)

        internal fun isEnchantable(stack: ItemStack): Boolean {
            val isGear = GearScore.armorSlot(stack) != null || GEAR_TAGS.any { stack.`is`(it) }
            return isGear && stack.isEnchantable &&
                PRECIOUS.any { stack.isValidRepairItem(it.getDefaultInstance()) }
        }
    }
}
