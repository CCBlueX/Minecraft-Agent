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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.stations.Anvil
import net.ccbluex.agent.skills.stations.ENCHANTED_BOOK
import net.ccbluex.agent.skills.stations.Enchanting
import net.ccbluex.agent.skills.stations.NETHERITE_INGOT
import net.ccbluex.agent.skills.stations.NETHERITE_UPGRADE_TEMPLATE
import net.ccbluex.agent.skills.stations.Smithing
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.AnvilMenu
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.EnchantmentMenu
import net.ccbluex.agent.world.GrindstoneMenu
import net.ccbluex.agent.world.SmithingMenu
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponentType
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.world.item.enchantment.ItemEnchantments
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantment as McEnchantment
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments

/**
 * The anvil, smithing table, enchanting table, grindstone and stasis trapdoors, with what was done at them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpStations(server: MockSmpServer) {

    var anvilOpsCompleted: Int = 0
    var smithingOpsCompleted: Int = 0
    var tableEnchantsCompleted: Int = 0
    var enchantTopRowCost: Int = 30
    var grindstoneOpsCompleted: Int = 0
    var xpLevelsPerItem: Int = 4
    var trapdoorsClosed: Int = 0
    var onStasisClosed: ((BlockPos) -> Unit)? = null

    val anvil: MockStation = MockAnvil(server, this)
    val smithingTable: MockStation = MockSmithingTable(server, this)
    val enchantingTable = MockEnchantingTable(server, this)
    val grindstone: MockStation = MockGrindstone(server, this)

    fun closeTrapdoor(pos: BlockPos) {
        trapdoorsClosed++
        onStasisClosed?.invoke(pos)
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private class MockAnvil(
    server: MockSmpServer,
    private val stations: MockSmpStations,
) : MockStation(server, size = 3, resultSlot = 2) {

    private var cost = 0

    override fun view(): ContainerMenu = object : View(), AnvilMenu {
        override val cost: Int get() = this@MockAnvil.cost
    }

    override fun takeResult(type: ContainerInput) {
        val player = server.mcPlayer
        if (!player.isCreative && player.experienceLevel < cost) return
        if (!player.isCreative) player.experienceLevel -= cost
        player.inventory.add(items[2])
        items[0] = McItemStack.EMPTY
        items[1].shrink(1)
        stations.anvilOpsCompleted++
    }

    override fun changed() {
        val (input, addition) = items
        val isBook = addition.item.toAgent() == ENCHANTED_BOOK
        val result = when {
            input.isEmpty || addition.isEmpty -> null
            isBook && input.item == addition.item -> merged(input, addition, DataComponents.STORED_ENCHANTMENTS)
            !input.isDamageableItem -> null
            isBook -> merged(input, addition, DataComponents.ENCHANTMENTS)
            else -> repaired(input, addition)
        }
        items[2] = result ?: McItemStack.EMPTY
        cost = if (result == null) 0 else if (isBook && input.isDamageableItem) 4 else 3
    }

    /** @agent gemini-4-neon */
    private fun merged(
        input: McItemStack,
        book: McItemStack,
        component: DataComponentType<ItemEnchantments>,
    ): McItemStack? {
        val present = input.getOrDefault(component, ItemEnchantments.EMPTY)
        val merged = ItemEnchantments.Mutable(present)
        for (entry in book.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY).entrySet()) {
            val enchantment = Enchantment.of(entry.key.registeredName)
            if (input.isDamageableItem && !Anvil.isCompatible(input.toAgent(), enchantment)) continue
            if (present.keySet().any { it != entry.key && !McEnchantment.areCompatible(it, entry.key) }) continue
            val level = present.getLevel(entry.key)
            val isSameLevel = level == entry.intValue
            val next = if (isSameLevel) minOf(level + 1, entry.key.value().maxLevel) else maxOf(level, entry.intValue)
            merged.set(entry.key, next)
        }
        val enchantments = merged.toImmutable()
        return if (enchantments == present) null else input.copy().apply { set(component, enchantments) }
    }

    private fun repaired(input: McItemStack, addition: McItemStack): McItemStack? {
        val isSameGear = addition.item == input.item
        val isMaterial = addition.item.toAgent() == MATERIALS[input.item.toAgent().id.substringBefore('_')]
        if (input.damageValue <= 0 || !isSameGear && !isMaterial) return null
        val max = input.maxDamage
        val repair = if (isSameGear) max - addition.damageValue + max / 8 else max / 4
        return input.copy().apply { damageValue = (input.damageValue - repair).coerceAtLeast(0) }
    }

    private companion object {
        private val MATERIALS = mapOf(
            "minecraft:diamond" to Items.DIAMOND,
            "minecraft:iron" to Items.IRON_INGOT,
            "minecraft:netherite" to NETHERITE_INGOT,
        )
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private class MockSmithingTable(
    server: MockSmpServer,
    private val stations: MockSmpStations,
) : MockStation(server, size = 4, resultSlot = SmithingMenu.RESULT_SLOT) {

    override fun view(): ContainerMenu = object : View(), SmithingMenu {
        override val hasRecipeError: Boolean
            get() = items.take(3).none { it.isEmpty } && items[SmithingMenu.RESULT_SLOT].isEmpty
    }

    override fun takeResult(type: ContainerInput) {
        server.mcPlayer.inventory.add(items[SmithingMenu.RESULT_SLOT])
        for (slot in 0..2) items[slot].shrink(1)
        stations.smithingOpsCompleted++
    }

    override fun changed() {
        val (template, base, addition) = items
        val upgraded = Smithing.DIAMOND_TO_NETHERITE[base.item.toAgent()]
        val isValid =
            template.item.toAgent() == NETHERITE_UPGRADE_TEMPLATE && addition.item.toAgent() == NETHERITE_INGOT
        items[SmithingMenu.RESULT_SLOT] = if (!isValid || upgraded == null) {
            McItemStack.EMPTY
        } else {
            McItemStack(upgraded.toMinecraft(), 1).apply {
                set(DataComponents.ENCHANTMENTS, base.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY))
                damageValue = base.damageValue
            }
        }
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockEnchantingTable(
    server: MockSmpServer,
    private val stations: MockSmpStations,
) : MockStation(server, size = 2) {

    private val costs: List<Int>
        get() = offered(stations.enchantTopRowCost.let { listOf(it / 4, it / 2, it) }, 0)

    override fun view(): ContainerMenu = object : View(), EnchantmentMenu {
        override val costs: List<Int> get() = this@MockEnchantingTable.costs
        override val enchantClue: List<Int> get() = offered(listOf(0, 0, 0), -1)
        override val levelClue: List<Int> get() = offered(listOf(1, 2, 4), -1)
    }

    private fun offered(values: List<Int>, none: Int): List<Int> =
        if (Enchanting.isEnchantable(items[EnchantmentMenu.ITEM_SLOT].toAgent())) values else values.map { none }

    fun press(button: Int) {
        val cost = costs.getOrNull(button) ?: return
        val lapis = items[EnchantmentMenu.LAPIS_SLOT]
        val player = server.mcPlayer
        if (cost <= 0) return
        if (!player.isCreative) {
            val hasLapis = lapis.item.toAgent() == Item.of("lapis_lazuli") && lapis.count > button
            if (player.experienceLevel < cost || !hasLapis) return
            player.experienceLevel -= button + 1
            lapis.shrink(button + 1)
        }
        enchant(items[EnchantmentMenu.ITEM_SLOT], button + 2)
        stations.tableEnchantsCompleted++
    }

    private fun enchant(gear: McItemStack, tier: Int) {
        val lookup = server.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
        val enchantment = when (gear.item.toAgent().id.substringAfterLast('_')) {
            "sword" -> McEnchantments.SHARPNESS
            "pickaxe", "axe" -> McEnchantments.EFFICIENCY
            else -> McEnchantments.PROTECTION
        }
        gear.enchant(lookup.getOrThrow(enchantment), tier)
        if (tier >= 3) gear.enchant(lookup.getOrThrow(McEnchantments.UNBREAKING), 3)
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private class MockGrindstone(
    server: MockSmpServer,
    private val stations: MockSmpStations,
) : MockStation(server, size = 3, resultSlot = GrindstoneMenu.RESULT_SLOT) {

    override fun view(): ContainerMenu = object : View(), GrindstoneMenu {}

    override fun takeResult(type: ContainerInput) {
        server.mcPlayer.inventory.add(items[GrindstoneMenu.RESULT_SLOT])
        for (slot in 0..1) items[slot] = McItemStack.EMPTY
        server.mcPlayer.experienceLevel += stations.xpLevelsPerItem
        stations.grindstoneOpsCompleted++
    }

    override fun changed() {
        val source = items.take(2).singleOrNull { !it.isEmpty }
        items[GrindstoneMenu.RESULT_SLOT] = source?.let(::disenchanted) ?: McItemStack.EMPTY
    }

    private fun disenchanted(source: McItemStack): McItemStack? {
        val stack = source.toAgent()
        val isBook = stack.`is`(ENCHANTED_BOOK)
        val enchantments = if (isBook) stack.storedEnchantments else stack.enchantments
        return when {
            enchantments.keys.all { "curse" in it.id } -> null
            isBook -> McItemStack(Item.of("book").toMinecraft(), 1)
            else -> source.copy().apply { set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY) }
        }
    }
}
