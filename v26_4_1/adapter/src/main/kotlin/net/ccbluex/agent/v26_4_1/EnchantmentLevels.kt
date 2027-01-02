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

package net.ccbluex.agent.v26_4_1

import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Enchantments
import net.minecraft.util.RandomSource
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents
import net.minecraft.world.level.storage.loot.predicates.DamageSourceCondition
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition
import kotlin.math.roundToInt
import net.minecraft.world.item.enchantment.Enchantment as McEnchantment

/**
 * The enchantments of this stack and their levels. What an enchantment does decides whether it counts as Loyalty,
 * Density, Breach or Protection, whatever a data pack calls it.
 *
 * @agent claude-opus-5-6
 */
internal fun ItemStack.enchantmentLevels(): Map<Enchantment, Int> = buildMap {
    for (entry in enchantments.entrySet()) {
        val (enchantment, level) = entry.key.value() to entry.intValue
        for ((kind, effect) in KINDS) {
            if (enchantment.getEffects(effect).isNotEmpty()) merge(kind, level, Int::plus)
        }
        val protection = enchantment.protection(level)
        if (protection > 0) merge(Enchantments.PROTECTION, protection, Int::plus)
        val own = Enchantment.of(entry.key.id)
        if (own !in KINDS && own != Enchantments.PROTECTION) put(own, level)
    }
}

private val KINDS = mapOf(
    Enchantment.of("loyalty") to EnchantmentEffectComponents.TRIDENT_RETURN_ACCELERATION,
    Enchantments.DENSITY to EnchantmentEffectComponents.SMASH_DAMAGE_PER_FALLEN_BLOCK,
    Enchantments.BREACH to EnchantmentEffectComponents.ARMOR_EFFECTIVENESS,
)
private val RANDOM = RandomSource.createThreadSafe()

/**
 * How many levels of Protection it is worth at [level]: what it takes from any damage, not only from some kind.
 *
 * @agent claude-opus-5-6
 */
private fun McEnchantment.protection(level: Int): Int = getEffects(EnchantmentEffectComponents.DAMAGE_PROTECTION)
    .filter { effect -> effect.requirements.map { it.value().takesAnyDamage() }.orElse(true) }
    .fold(0f) { amount, effect -> effect.effect.process(level, RANDOM, amount) }
    .roundToInt()

/**
 * @agent claude-opus-5-6
 */
private fun LootItemCondition.takesAnyDamage(): Boolean = this is DamageSourceCondition && predicate.map { source ->
    source.tags.none { it.expected } && source.directEntity.isEmpty && source.sourceEntity.isEmpty &&
        source.isDirect.isEmpty
}.orElse(true)
