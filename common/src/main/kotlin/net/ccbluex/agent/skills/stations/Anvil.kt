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
import net.ccbluex.agent.world.AnvilMenu
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BooleanSupplier
import net.ccbluex.agent.world.item.Items
import net.ccbluex.agent.world.item.durabilityRatio

/**
 * Merges equal enchanted books, puts books on gear and repairs gear below [repairDurabilityThreshold] at an anvil.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Anvil @JvmOverloads constructor(
    range: Double = 16.0,
    private val maxLevelCost: Int = 30,
    private val repairDurabilityThreshold: Double = 0.55,
) : Station {
    override val name: String = "Anvil"

    /**
     * The level a job that failed needs, so the bot does not try it again and again.
     */
    private val neededLevels = HashMap<List<Any>, Int>()

    private val block = StationBlock(ANVILS, range, RESULT_SLOT) { it as? AnvilMenu }

    override fun canUse(agent: Agent, center: BlockPos): Boolean =
        nextWork(agent.body.player) != null && block.isAvailable(agent, center)

    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        val player = agent.body.player
        val work = nextWork(player) ?: return 0
        return agent.withGear(work.slot) { slot ->
            block.use(agent, center, abort) {
                place(slot, 0)
                place(work.additionSlot, 1)
                val isReady = await { !item(RESULT_SLOT).isEmpty && (player.isCreative || menu.cost > 0) }
                val needed = if (isReady) neededLevel(player, menu.cost) else player.experienceLevel + 1
                if (isOpen && !item(0).isEmpty && !item(1).isEmpty) neededLevels[work.ingredients] = needed
                if (player.experienceLevel >= needed && take(RESULT_SLOT)) 1 else 0
            }
        }
    }

    private fun neededLevel(player: Player, cost: Int): Int = when {
        player.isCreative -> 0
        cost > maxLevelCost -> Int.MAX_VALUE
        else -> cost
    }

    private fun nextWork(player: Player): Work? {
        if (!player.isCreative && player.experienceLevel <= 0) return null
        val inventory = player.inventory
        val books = inventory.stacks.withIndex()
            .filter { (_, stack) -> stack.`is`(Items.ENCHANTED_BOOK) && stack.storedEnchantments.isNotEmpty() }
        return (merges(books) + books.asSequence().flatMap { uses(inventory, it) } + repairs(inventory))
            .map { (slot, addition) -> Work(slot, addition, ingredients(inventory, slot, addition)) }
            .firstOrNull { player.experienceLevel >= (neededLevels[it.ingredients] ?: 0) }
    }

    private fun merges(books: List<IndexedValue<ItemStack>>): Sequence<Pair<Int, Int>> =
        books.asSequence().flatMapIndexed { position, (index, book) ->
            val upgradable = book.storedEnchantments.filter { (type, level) -> level < type.maxLevel }
            books.drop(position + 1)
                .filter { (_, other) -> upgradable.any { (type, level) -> other.storedEnchantments[type] == level } }
                .map { index to it.index }
        }

    private fun uses(inventory: Inventory, book: IndexedValue<ItemStack>): Sequence<Pair<Int, Int>> =
        book.value.storedEnchantments.asSequence().filter { !it.key.isCurse }.flatMap { (type, level) ->
            GEAR_SLOTS.filter { slot ->
                val gear = inventory.getItem(slot)
                type.canEnchant(gear) && gear.getEnchantmentLevel(type) < level &&
                    gear.enchantments.keys.all { it === type || Enchantment.areCompatible(it, type) }
            }.map { it to book.index }
        }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun repairs(inventory: Inventory): Sequence<Pair<Int, Int>> = GEAR_SLOTS.asSequence().mapNotNull { slot ->
        val gear = inventory.getItem(slot)
        if (!gear.isDamageableItem || gear.durabilityRatio >= repairDurabilityThreshold) return@mapNotNull null
        val stacks = inventory.stacks
        val addition = stacks.indices.firstOrNull { gear.isValidRepairItem(stacks[it]) }
            ?: stacks.indices.firstOrNull {
                it != slot && stacks[it].`is`(gear.item) && stacks[it].enchantments.isEmpty()
            }
        addition?.let { slot to it }
    }

    private fun ingredients(inventory: Inventory, vararg slots: Int): List<Any> = slots.map {
        val stack = inventory.getItem(it)
        listOf(stack.item, stack.count, stack.damageValue, stack.enchantments, stack.storedEnchantments)
    }

    private class Work(val slot: Int, val additionSlot: Int, val ingredients: List<Any>)

    private companion object {
        const val RESULT_SLOT = 2

        val ANVILS = setOf(Block.of("anvil"), Block.of("chipped_anvil"), Block.of("damaged_anvil"))
    }
}
