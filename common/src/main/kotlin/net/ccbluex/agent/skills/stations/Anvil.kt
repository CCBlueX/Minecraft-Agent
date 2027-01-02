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
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.world.AnvilMenu
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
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
            .filter { (_, stack) -> stack.`is`(ENCHANTED_BOOK) && stack.storedEnchantments.isNotEmpty() }
        return (merges(books) + books.asSequence().flatMap { uses(inventory, it) } + repairs(inventory))
            .map { (slot, addition) -> Work(slot, addition, ingredients(inventory, slot, addition)) }
            .firstOrNull { player.experienceLevel >= (neededLevels[it.ingredients] ?: 0) }
    }

    private fun merges(books: List<IndexedValue<ItemStack>>): Sequence<Pair<Int, Int>> =
        books.asSequence().flatMapIndexed { position, (index, book) ->
            val upgradable = book.storedEnchantments.filter { (type, level) -> level < maxLevel(type) }
            books.drop(position + 1)
                .filter { (_, other) -> upgradable.any { (type, level) -> other.storedEnchantments[type] == level } }
                .map { index to it.index }
        }

    private fun uses(inventory: Inventory, book: IndexedValue<ItemStack>): Sequence<Pair<Int, Int>> =
        book.value.storedEnchantments.asSequence().flatMap { (type, level) ->
            GEAR_SLOTS.filter { slot ->
                val gear = inventory.getItem(slot)
                isCompatible(gear, type) && gear.getEnchantmentLevel(type) < level
            }.map { it to book.index }
        }

    /** @agent gemini-4-neon */
    private fun repairs(inventory: Inventory): Sequence<Pair<Int, Int>> = GEAR_SLOTS.asSequence().mapNotNull { slot ->
        val gear = inventory.getItem(slot)
        if (!gear.isDamageableItem || gear.durabilityRatio >= repairDurabilityThreshold) return@mapNotNull null
        val stacks = inventory.stacks
        val material = MATERIALS.entries.firstOrNull { (tier, _) -> gear.item.id.startsWith("minecraft:$tier") }?.value
        val addition = stacks.indices.firstOrNull { material != null && stacks[it].`is`(material) }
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

    internal companion object {
        private const val RESULT_SLOT = 2

        private val ANVILS = setOf(Block.of("anvil"), Block.of("chipped_anvil"), Block.of("damaged_anvil"))

        private val MATERIALS = mapOf(
            "diamond_" to Items.DIAMOND,
            "iron_" to Items.IRON_INGOT,
            "netherite_" to NETHERITE_INGOT,
        )

        private val LEVELS = listOf(
            5 to setOf("sharpness", "smite", "efficiency", "power"),
            4 to setOf(
                "protection", "fire_protection", "blast_protection", "projectile_protection", "feather_falling",
            ),
            3 to setOf(
                "thorns", "depth_strider", "soul_speed", "looting", "sweeping_edge", "fortune", "unbreaking",
            ),
            2 to setOf("fire_aspect", "knockback"),
        )

        private val EXCLUSIVE = listOf(
            setOf("protection", "fire_protection", "blast_protection", "projectile_protection"),
            setOf("frost_walker", "depth_strider"),
            setOf("infinity", "mending"),
            setOf("sharpness", "smite", "bane_of_arthropods", "impaling", "density", "breach"),
            setOf("fortune", "silk_touch"),
        )

        private fun maxLevel(enchantment: Enchantment): Int =
            LEVELS.firstOrNull { (_, names) -> enchantment.id.removePrefix("minecraft:") in names }?.first ?: 1

        /** @agent gemini-4-neon */
        internal fun isCompatible(gear: ItemStack, enchantment: Enchantment): Boolean {
            if (gear.isEmpty || !gear.isDamageableItem) return false
            val id = enchantment.id.removePrefix("minecraft:")
            val conflicts = gear.enchantments.keys.any { existing ->
                val other = existing.id.removePrefix("minecraft:")
                other != id && EXCLUSIVE.any { id in it && other in it }
            }
            if (conflicts) return false
            val kind = gear.item.id.substringAfterLast('_')
            return when (id) {
                "mending", "unbreaking" -> true
                "protection", "fire_protection", "blast_protection", "projectile_protection", "thorns" ->
                    GearScore.armorSlot(gear) != null
                "feather_falling", "depth_strider", "soul_speed" -> GearScore.armorSlot(gear) == EquipmentSlot.FEET
                "sharpness", "smite", "looting", "fire_aspect", "knockback", "sweeping_edge" -> kind == "sword"
                "efficiency", "fortune", "silk_touch" -> kind in setOf("pickaxe", "axe", "shovel")
                else -> false
            }
        }
    }
}
