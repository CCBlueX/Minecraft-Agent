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

import net.ccbluex.agent.navigation.PlaceableBlocks
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.item.Item
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import java.util.IdentityHashMap

/**
 * The items, blocks and entity types of a game by the numbers the library knows them by; item 0 is air.
 *
 * @agent claude-opus-5-6
 */
internal class Catalog(blocks: List<String>, entityTypes: List<String>) {
    private val items = listOf(Item.AIR) + Item.all().filter { it !== Item.AIR }.sortedBy { it.id }
    private val itemIds = IdentityHashMap<Item, Int>(items.size).also {
        items.forEachIndexed { index, item -> it[item] = index }
    }
    private val kinds = entityTypes.withIndex().associate { (index, type) -> type to index }

    val segment: MemorySegment = Arena.ofConfined().use { arena ->
        val table = arena.allocate(ITEM * items.size, Int.SIZE_BYTES.toLong())
        items.forEachIndexed { index, item -> write(item, table, index * ITEM) }
        val names = listOf(items.map { it.id }, blocks, entityTypes).map { names ->
            names.joinToString("\n", postfix = "\n") { it.removePrefix("minecraft:") }.encodeToByteArray()
        }
        val (itemNames, blockNames, entityNames) = names.map { arena.allocateFrom(JAVA_BYTE, *it) }
        create(Arena.ofAuto(), FREE) { out ->
            NEW.invoke(
                table, items.size, itemNames, names[0].size, blockNames, names[1].size, entityNames, names[2].size,
                shootSpeeds(arena), out,
            )
        }
    }

    /**
     * The number of [item], air for one the game does not have.
     */
    fun idOf(item: Item): Int = itemIds[item] ?: 0

    fun item(id: Int): Item = items.getOrElse(id) { Item.AIR }

    /**
     * The number of an entity type, one past the last for one the game does not name.
     */
    fun kindOf(typeId: String): Int = kinds[typeId] ?: kinds.size

    private fun write(item: Item, to: MemorySegment, offset: Long) {
        val stack = item.getDefaultInstance()
        val hand = EquipmentSlot.MAINHAND
        to.set(JAVA_INT, offset, stack.maxStackSize)
        to.set(JAVA_INT, offset + 4, stack.maxDamage)
        to.set(JAVA_FLOAT, offset + 8, stack.computeAttribute(Attributes.ATTACK_DAMAGE, 0.0, hand).toFloat())
        to.set(JAVA_FLOAT, offset + 12, stack.computeAttribute(Attributes.ATTACK_SPEED, 0.0, hand).toFloat())
        to.set(JAVA_BYTE, offset + 16, (stack.food?.nutrition ?: 0).toByte())
        to.set(JAVA_BYTE, offset + 17, if (PlaceableBlocks.DEFAULT.isPlaceable(stack)) 1 else 0)
    }

    /**
     * What a bow shoots with by the ticks it was drawn for, then a pearl and a trident; 0 is no shot.
     */
    private fun shootSpeeds(arena: Arena): MemorySegment {
        val bow = List(DRAWN + 1) { Shot.bow(it) }
        val speeds = (bow + Shot.pearl(Mechanics.MODERN) + Shot.trident()).map { it?.speed ?: 0.0 }
        return arena.allocateFrom(JAVA_DOUBLE, *speeds.toDoubleArray())
    }

    private companion object {
        const val DRAWN = 20
        const val ITEM = 20L
        val NEW = NativeLibrary.function(
            "ma_catalog_new", ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS,
            ADDRESS,
        )
        val FREE = NativeLibrary.function("ma_catalog_free", ADDRESS)
    }
}
