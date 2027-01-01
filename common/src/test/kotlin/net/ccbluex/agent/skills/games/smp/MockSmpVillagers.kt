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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.skills.stations.ENCHANTED_BOOK
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.MerchantMenu
import net.ccbluex.agent.world.MerchantOffer
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.enchantment.ItemEnchantments
import net.minecraft.world.entity.npc.villager.Villager as McVillager
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantment as McEnchantment

/**
 * @agent gemini-4-neon
 */
internal data class MockOffer(
    val costA: McItemStack,
    val costB: McItemStack = McItemStack.EMPTY,
    val result: McItemStack,
    val maxUses: Int = 16,
    var uses: Int = 0,
) {
    val isOutOfStock: Boolean get() = uses >= maxUses

    fun toAgent(): MerchantOffer = MerchantOffer(
        costA = costA.copy().toAgent(),
        costB = costB.copy().toAgent(),
        result = result.copy().toAgent(),
        uses = uses,
        maxUses = maxUses,
    )
}

/**
 * Villagers with offers that sell out, and their trading menu.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpVillagers(server: MockSmpServer) : MockStation(server, size = 3, resultSlot = 2) {

    val villagerOffers = HashMap<Int, MutableList<MockOffer>>()
    var villagerOpens: Int = 0
    var villagerTradesCompleted: Int = 0

    private val villagers = ArrayList<McVillager>()
    private var offers: List<MockOffer> = emptyList()
    private var selected: MockOffer? = null

    fun spawnVillager(pos: Vec3, offers: List<MockOffer>): McVillager {
        val villager = McVillager(EntityTypes.VILLAGER, server.level)
        villager.snapTo(pos.x, pos.y, pos.z, 0f, 0f)
        server.level.add(villager)
        villagers += villager
        villagerOffers[villager.id] = offers.toMutableList()
        return villager
    }

    fun tick() {
        for (villager in villagers) villager.tickCount++
    }

    fun interact(target: Entity): Boolean {
        offers = villagerOffers[target.id] ?: return false
        villagerOpens++
        server.menus.openStation(this)
        return true
    }

    override fun view(): ContainerMenu = object : View(), MerchantMenu {
        override val offers: List<MerchantOffer> get() = this@MockSmpVillagers.offers.map(MockOffer::toAgent)
    }

    fun select(index: Int) {
        val offer = offers.getOrNull(index) ?: return
        close()
        selected = offer
        if (!offer.isOutOfStock) {
            items[0] = takeFromInventory(offer.costA)
            items[1] = takeFromInventory(offer.costB)
        }
        changed()
    }

    override fun close() {
        selected = null
        super.close()
    }

    override fun takeResult(type: ContainerInput) {
        val offer = selected ?: return
        server.mcPlayer.inventory.add(items[2])
        items[0].shrink(offer.costA.count)
        items[1].shrink(offer.costB.count)
        offer.uses++
        villagerTradesCompleted++
    }

    override fun changed() {
        val offer = selected?.takeIf { !it.isOutOfStock && isPaid(items[0], it.costA) && isPaid(items[1], it.costB) }
        items[2] = offer?.result?.copy() ?: McItemStack.EMPTY
    }

    private fun isPaid(paid: McItemStack, cost: McItemStack): Boolean =
        cost.isEmpty || !paid.isEmpty && paid.item == cost.item && paid.count >= cost.count

    private fun takeFromInventory(cost: McItemStack): McItemStack {
        var missing = cost.count
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = server.mcPlayer.inventory.getItem(slot)
            if (missing <= 0 || stack.isEmpty || stack.item != cost.item) continue
            missing -= stack.split(missing).count
        }
        return if (missing < cost.count) McItemStack(cost.item, cost.count - missing) else McItemStack.EMPTY
    }

    companion object {
        fun enchantedBook(level: TestLevel, vararg enchants: Pair<ResourceKey<McEnchantment>, Int>): McItemStack {
            val lookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
            val stored = ItemEnchantments.Mutable(ItemEnchantments.EMPTY)
            for ((key, lvl) in enchants) stored.set(lookup.getOrThrow(key), lvl)
            val book = McItemStack(ENCHANTED_BOOK.toMinecraft(), 1)
            book.set(DataComponents.STORED_ENCHANTMENTS, stored.toImmutable())
            return book
        }

        fun enchantedGear(
            level: TestLevel,
            item: Item,
            damage: Int = 0,
            vararg enchants: Pair<ResourceKey<McEnchantment>, Int>,
        ): McItemStack {
            val lookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
            return McItemStack(item.toMinecraft(), 1).apply {
                for ((key, lvl) in enchants) enchant(lookup.getOrThrow(key), lvl)
                if (damage > 0) damageValue = damage
            }
        }
    }
}
