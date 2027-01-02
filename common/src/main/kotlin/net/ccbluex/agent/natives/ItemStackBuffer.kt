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

package net.ccbluex.agent.natives

import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffectInstance
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.ItemStack
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT

/**
 * Records of [size] bytes in native memory, which grows and is used again after [clear].
 *
 * @agent claude-opus-5-6
 */
internal class RecordBuffer(private val size: Long) {
    var segment: MemorySegment = allocate(16 * size)
        private set
    var count: Int = 0
        private set

    /**
     * The offset of a new record, which still holds what an earlier one left there.
     */
    fun add(): Long {
        val offset = count * size
        if (offset == segment.byteSize()) segment = allocate(2 * offset).copyFrom(segment)
        count++
        return offset
    }

    fun clear() {
        count = 0
    }

    private fun allocate(bytes: Long): MemorySegment = Arena.ofAuto().allocate(bytes, Long.SIZE_BYTES.toLong())
}

/**
 * Item stacks for the library, with their enchantments and effects, those it does not know left out.
 *
 * @agent claude-opus-5-6
 */
internal class ItemStackBuffer(private val catalog: Catalog) {
    val stacks = RecordBuffer(32)
    val components = RecordBuffer(ComponentsBuffer.SIZE)
    val enchantments = RecordBuffer(2)
    val effects = RecordBuffer(8)

    /**
     * Attacks a second with a bare hand of who holds the stacks added from now on.
     */
    var attackSpeed: Double = Attributes.DEFAULT_ATTACK_SPEED

    fun clear() {
        stacks.clear()
        components.clear()
        enchantments.clear()
        effects.clear()
    }

    /**
     * Adds [stack] and returns its index.
     */
    fun add(stack: ItemStack): Int {
        val index = stacks.count
        val offset = stacks.add()
        val isEmpty = stack.isEmpty
        val firstEnchantment = enchantments.count
        if (!isEmpty) stack.enchantments.forEach { (enchantment, level) -> add(enchantment, level) }
        val to = stacks.segment
        to.set(JAVA_INT, offset, if (isEmpty) 0 else stack.count)
        to.set(JAVA_INT, offset + 4, if (isEmpty) 0 else stack.damageValue)
        to.set(JAVA_INT, offset + 8, firstEnchantment)
        to.set(JAVA_INT, offset + 12, enchantments.count - firstEnchantment)
        add(if (isEmpty) emptyList() else stack.potionEffects.orEmpty(), to, offset + 16)
        val isPlain = attackSpeed == Attributes.DEFAULT_ATTACK_SPEED &&
            (isEmpty || ItemStack.isSameItemSameComponents(stack, stack.item.getDefaultInstance()))
        if (!isPlain) ComponentsBuffer.write(stack, attackSpeed, components)
        to.set(JAVA_INT, offset + 24, if (isPlain) 0 else components.count)
        to.set(JAVA_SHORT, offset + 28, (if (isEmpty) 0 else catalog.idOf(stack.item)).toShort())
        return index
    }

    /**
     * Adds [all] and writes where they are to [to].
     */
    fun add(all: Collection<MobEffectInstance>, to: MemorySegment, offset: Long) {
        val first = effects.count
        for (effect in all) {
            val kind = EFFECTS[effect.effect] ?: continue
            val record = effects.add()
            val duration = if (effect.isInfiniteDuration) Int.MAX_VALUE else effect.duration
            effects.segment.set(JAVA_INT, record, duration)
            effects.segment.set(JAVA_BYTE, record + 4, kind.toByte())
            effects.segment.set(JAVA_BYTE, record + 5, effect.amplifier.toByte())
        }
        to.set(JAVA_INT, offset, first)
        to.set(JAVA_INT, offset + 4, effects.count - first)
    }

    private fun add(enchantment: Enchantment, level: Int) {
        val kind = ENCHANTMENTS[enchantment] ?: return
        val record = enchantments.add()
        enchantments.segment.set(JAVA_BYTE, record, kind.toByte())
        enchantments.segment.set(JAVA_BYTE, record + 1, level.toByte())
    }

    private companion object {
        val ENCHANTMENTS: Map<Enchantment, Int> = listOf(
            "breach", "density", "efficiency", "fire_aspect", "fortune", "knockback", "loyalty", "protection",
            "silk_touch", "wind_burst",
        ).withIndex().associate { (index, id) -> Enchantment.of(id) to index }

        val EFFECTS: Map<MobEffect, Int> = listOf(
            "speed", "slowness", "strength", "weakness", "regeneration", "poison", "resistance", "fire_resistance",
            "hunger", "absorption", "instant_health",
        ).withIndex().associate { (index, id) -> MobEffect.of(id) to index }
    }
}
