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
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.world.GrindstoneMenu
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BooleanSupplier
import net.ccbluex.agent.world.item.Items

/**
 * Takes the enchantments off gear and books not worth keeping at a grindstone, for the experience and a plain item,
 * up to [maxItemsPerPass] at a time once it carries [minDisenchantableSlots] of them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Grindstone @JvmOverloads constructor(
    range: Double = 16.0,
    private val keepNetherite: Boolean = true,
    private val keepDiamondMaxTier: Boolean = true,
    private val minDisenchantableSlots: Int = 1,
    private val maxItemsPerPass: Int = 8,
) : Station {
    override val name: String = "Grindstone"

    private val block = StationBlock(
        setOf(Block.of("grindstone")), range, GrindstoneMenu.RESULT_SLOT,
    ) { it as? GrindstoneMenu }

    override fun canUse(agent: Agent, center: BlockPos): Boolean =
        hasEnoughTrash(agent) && block.isAvailable(agent, center)

    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        if (!hasEnoughTrash(agent)) return 0
        val inventory = agent.body.player.inventory
        return block.use(agent, center, abort) {
            var disenchanted = 0
            while (disenchanted < maxItemsPerPass && isOpen) {
                val slot = inventory.stacks.indexOfFirst(::isTrash)
                if (slot < 0) break
                place(slot, GrindstoneMenu.INPUT_SLOT)
                if (!await { !item(GrindstoneMenu.RESULT_SLOT).isEmpty } || !take(GrindstoneMenu.RESULT_SLOT)) break
                disenchanted++
            }
            disenchanted
        }
    }

    private fun hasEnoughTrash(agent: Agent): Boolean =
        agent.body.level.mechanics != Mechanics.V1_8 &&
            agent.body.player.inventory.stacks.count(::isTrash) >= minDisenchantableSlots.coerceAtLeast(1)

    private fun isTrash(stack: ItemStack): Boolean {
        if (stack.isEmpty || !stack.isDamageableItem && !stack.`is`(Items.ENCHANTED_BOOK)) return false
        val enchantments = if (stack.`is`(Items.ENCHANTED_BOOK)) stack.storedEnchantments else stack.enchantments
        return enchantments.keys.any { !it.isCurse } && !isKept(stack, enchantments)
    }

    private fun isKept(stack: ItemStack, enchantments: Map<Enchantment, Int>): Boolean {
        val isHighTier = enchantments.any { (type, level) -> level >= (KEPT_LEVELS[type.id] ?: Int.MAX_VALUE) }
        return when {
            keepNetherite && "netherite_" in stack.item.id -> true
            enchantments.keys.any { it.id in KEPT } -> true
            stack.`is`(Items.ENCHANTED_BOOK) -> isHighTier
            else -> keepDiamondMaxTier && "diamond_" in stack.item.id && (enchantments.size >= 3 || isHighTier)
        }
    }

    private companion object {
        private val KEPT = setOf("minecraft:mending", "minecraft:silk_touch")

        private val KEPT_LEVELS = mapOf(
            "minecraft:protection" to 4,
            "minecraft:sharpness" to 4,
            "minecraft:efficiency" to 4,
            "minecraft:power" to 4,
            "minecraft:feather_falling" to 4,
            "minecraft:looting" to 3,
            "minecraft:fortune" to 3,
            "minecraft:unbreaking" to 3,
        )
    }
}
