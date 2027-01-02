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
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT

/**
 * What the library knows of a stack besides its item, count, damage, enchantments and effects, in the hand of who
 * attacks with a bare one as fast as an attack speed says.
 *
 * @agent claude-opus-5-6
 */
internal object ComponentsBuffer {
    const val SIZE = 52L

    fun write(stack: ItemStack, attackSpeed: Double, to: RecordBuffer) {
        val offset = to.add()
        write(stack, attackSpeed, to.segment, offset)
    }

    fun write(stack: ItemStack, attackSpeed: Double, to: MemorySegment, offset: Long) {
        val slot = stack.equipmentSlot?.takeIf { it in SLOTS }
        val food = stack.food
        to.set(JAVA_INT, offset, stack.maxStackSize)
        to.set(JAVA_INT, offset + 4, stack.maxDamage)
        to.set(JAVA_FLOAT, offset + 8, stack.attackDamage)
        to.set(JAVA_FLOAT, offset + 12, stack.attackSpeed(attackSpeed).toFloat())
        to.set(JAVA_FLOAT, offset + 16, stack.minimumAttackCharge)
        to.set(JAVA_FLOAT, offset + 20, slot.worth(stack, Attributes.ARMOR))
        to.set(JAVA_FLOAT, offset + 24, slot.worth(stack, Attributes.ARMOR_TOUGHNESS))
        to.set(JAVA_FLOAT, offset + 28, stack.disableCooldownScale)
        to.set(JAVA_SHORT, offset + 32, stack.disableBlockingTicks.coerceAtMost(LONGEST).toShort())
        to.set(JAVA_SHORT, offset + 34, stack.consumeTicks.coerceAtMost(LONGEST).toShort())
        to.set(JAVA_SHORT, offset + 36, stack.chargeTicks.coerceAtMost(LONGEST).toShort())
        to.set(JAVA_BYTE, offset + 38, (food?.nutrition ?: 0).coerceAtMost(UByte.MAX_VALUE.toInt()).toByte())
        to.set(JAVA_BYTE, offset + 39, (stack.fireworkFlightDuration ?: 0).toByte())
        to.set(JAVA_BYTE, offset + 40, SLOTS.indexOf(slot).toByte())
        to.set(JAVA_BYTE, offset + 41, kindOf(stack.chargedProjectiles))
        to.set(JAVA_BYTE, offset + 42, byte(stack.isPiercing))
        to.set(JAVA_BYTE, offset + 43, byte(stack.blocksAttacks))
        to.set(JAVA_BYTE, offset + 44, byte(stack.isGlider))
        to.set(JAVA_BYTE, offset + 45, byte(stack.protectsFromDeath))
        to.set(JAVA_BYTE, offset + 46, byte(stack.isHealing))
        to.set(JAVA_BYTE, offset + 47, byte(stack.isHarmful))
        to.set(JAVA_BYTE, offset + 48, byte(stack.canThrow))
        to.set(JAVA_BYTE, offset + 49, byte(stack.`is`(ItemTags.ARROWS)))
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
