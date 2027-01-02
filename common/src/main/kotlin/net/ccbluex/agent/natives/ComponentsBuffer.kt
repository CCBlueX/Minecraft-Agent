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

import net.ccbluex.agent.world.entity.Attribute
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT

/**
 * What the library knows of a stack besides its item, count, damage, enchantments and effects.
 *
 * @agent claude-opus-5-6
 */
internal object ComponentsBuffer {
    const val SIZE = 48L

    fun write(stack: ItemStack, to: RecordBuffer) {
        val offset = to.add()
        write(stack, to.segment, offset)
    }

    fun write(stack: ItemStack, to: MemorySegment, offset: Long) {
        val hand = EquipmentSlot.MAINHAND
        val slot = stack.equipmentSlot?.takeIf { it in SLOTS }
        val food = stack.food
        to.set(JAVA_INT, offset, stack.maxStackSize)
        to.set(JAVA_INT, offset + 4, stack.maxDamage)
        to.set(JAVA_FLOAT, offset + 8, stack.attackDamage)
        to.set(JAVA_FLOAT, offset + 12, stack.computeAttribute(Attributes.ATTACK_SPEED, 4.0, hand).toFloat())
        to.set(JAVA_FLOAT, offset + 16, stack.minimumAttackCharge)
        to.set(JAVA_FLOAT, offset + 20, slot.worth(stack, Attributes.ARMOR))
        to.set(JAVA_FLOAT, offset + 24, slot.worth(stack, Attributes.ARMOR_TOUGHNESS))
        to.set(JAVA_SHORT, offset + 28, stack.disableBlockingTicks.coerceAtMost(LONGEST).toShort())
        to.set(JAVA_SHORT, offset + 30, stack.consumeTicks.coerceAtMost(LONGEST).toShort())
        to.set(JAVA_SHORT, offset + 32, stack.chargeTicks.coerceAtMost(LONGEST).toShort())
        to.set(JAVA_BYTE, offset + 34, (food?.nutrition ?: 0).coerceAtMost(UByte.MAX_VALUE.toInt()).toByte())
        to.set(JAVA_BYTE, offset + 35, (stack.fireworkFlightDuration ?: 0).toByte())
        to.set(JAVA_BYTE, offset + 36, SLOTS.indexOf(slot).toByte())
        to.set(JAVA_BYTE, offset + 37, kindOf(stack.chargedProjectiles))
        to.set(JAVA_BYTE, offset + 38, flag(stack.isPiercing))
        to.set(JAVA_BYTE, offset + 39, flag(stack.blocksAttacks))
        to.set(JAVA_BYTE, offset + 40, flag(stack.canGlideUsing(EquipmentSlot.CHEST)))
        to.set(JAVA_BYTE, offset + 41, flag(stack.protectsFromDeath))
        to.set(JAVA_BYTE, offset + 42, flag(food?.canAlwaysEat == true))
        to.set(JAVA_BYTE, offset + 43, flag(stack.isHarmful))
        to.set(JAVA_BYTE, offset + 44, flag(stack.canThrow))
    }

    private fun EquipmentSlot?.worth(stack: ItemStack, attribute: Attribute): Float =
        if (this == null) 0f else stack.computeAttribute(attribute, 0.0, this).toFloat()

    private fun kindOf(charge: List<ItemStack>): Byte = when {
        charge.isEmpty() -> -1
        charge.any { it.`is`(Items.FIREWORK_ROCKET) } -> 1
        else -> 0
    }

    private val SLOTS = listOf(EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD)
    private const val LONGEST = 0xFFFF
}

/**
 * @agent claude-opus-5-6
 */
internal fun flag(value: Boolean): Byte = if (value) 1 else 0
