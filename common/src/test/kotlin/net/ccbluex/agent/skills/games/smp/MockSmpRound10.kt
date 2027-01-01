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
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.AnvilMenu
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.MerchantMenu
import net.ccbluex.agent.world.MerchantOffer
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.enchantment.ItemEnchantments
import net.minecraft.world.entity.npc.villager.Villager as McVillager
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantment as McEnchantment

/**
 * Round 10 mock-server extensions: villager [MerchantMenu] trading halls, XP-gated [AnvilMenu] book enchanting and
 * material/combine gear repairs, plus zero-cost glass-bottle water filling and ripe Nether wart drops.
 *
 * @agent gemini-4-neon
 */
internal class MockSmpRound10(private val server: MockSmpServer) {

    data class MockOffer(
        val costA: McItemStack,
        val costB: McItemStack = McItemStack.EMPTY,
        val result: McItemStack,
        val maxUses: Int = 16,
        var uses: Int = 0,
    ) {
        val isOutOfStock: Boolean get() = uses >= maxUses

        fun toAgentOffer(): MerchantOffer = MerchantOffer(
            costA = costA.copy().toAgent(),
            costB = costB.copy().toAgent(),
            result = result.copy().toAgent(),
            uses = uses,
            maxUses = maxUses,
        )
    }

    val villagerOffers = HashMap<Int, MutableList<MockOffer>>()
    var villagerOpens: Int = 0
    var villagerTradesCompleted: Int = 0
    var anvilOpsCompleted: Int = 0
    var waterBottlesFilled: Int = 0
    var wartHarvested: Int = 0

    private var activeVillagerId: Int? = null
    private var selectedOfferIndex: Int = -1
    private val merchantSlots = Array(3) { McItemStack.EMPTY }
    private var merchantCarried: McItemStack = McItemStack.EMPTY

    private val anvilSlots = Array(3) { McItemStack.EMPTY }
    private var anvilCarried: McItemStack = McItemStack.EMPTY
    private var anvilCost: Int = 0

    fun spawnVillager(pos: Vec3, offers: List<MockOffer>): McVillager {
        val villager = McVillager(EntityTypes.VILLAGER, server.level).apply {
            snapTo(pos.x, pos.y, pos.z, 0f, 0f)
        }
        server.level.add(villager)
        villagerOffers[villager.id] = offers.toMutableList()
        return villager
    }

    fun handleInteract(target: Entity): Boolean {
        if (target.id !in villagerOffers) return false
        server.menus.openMerchantMenu(target.id)
        return true
    }

    fun openMerchant(villagerId: Int): MerchantMenu {
        villagerOpens++
        activeVillagerId = villagerId
        selectedOfferIndex = -1
        merchantSlots.fill(McItemStack.EMPTY)
        merchantCarried = McItemStack.EMPTY
        return object : MerchantMenu {
            override val offers: List<MerchantOffer>
                get() = villagerOffers[activeVillagerId].orEmpty().map(MockOffer::toAgentOffer)
            override val carried: ItemStack get() = merchantCarried.toAgent()
            override val slots: List<Slot> get() = buildMenuSlots(merchantSlots)
        }
    }

    fun selectMerchantTrade(index: Int) {
        val offers = villagerOffers[activeVillagerId] ?: return
        val offer = offers.getOrNull(index) ?: return
        returnMerchantInputs()
        selectedOfferIndex = index
        if (offer.isOutOfStock) return
        moveFromInventory(offer.costA.item.toAgent(), offer.costA.count)?.let { merchantSlots[0] = it }
        if (!offer.costB.isEmpty) {
            moveFromInventory(offer.costB.item.toAgent(), offer.costB.count)?.let { merchantSlots[1] = it }
        }
        refreshMerchantResult()
    }

    fun handleMerchantClick(slotIndex: Int, type: ContainerInput) {
        if (slotIndex < 0) {
            merchantCarried = McItemStack.EMPTY
            return
        }
        if (slotIndex == 2) {
            completeMerchantTrade()
            return
        }
        if (type == ContainerInput.QUICK_MOVE) {
            if (slotIndex in 0..1 && !merchantSlots[slotIndex].isEmpty) {
                server.mcPlayer.inventory.add(merchantSlots[slotIndex].copy())
                merchantSlots[slotIndex] = McItemStack.EMPTY
            }
            refreshMerchantResult()
            return
        }
        pickupSwap(merchantSlots, slotIndex, 3, ::merchantCarried) { merchantCarried = it }
        refreshMerchantResult()
    }

    fun closeMerchant() {
        returnMerchantInputs()
        if (!merchantCarried.isEmpty) {
            server.mcPlayer.inventory.add(merchantCarried.copy())
            merchantCarried = McItemStack.EMPTY
        }
        activeVillagerId = null
        selectedOfferIndex = -1
    }

    fun openAnvil(): AnvilMenu {
        anvilSlots.fill(McItemStack.EMPTY)
        anvilCarried = McItemStack.EMPTY
        anvilCost = 0
        return object : AnvilMenu {
            override val cost: Int get() = anvilCost
            override val carried: ItemStack get() = anvilCarried.toAgent()
            override val slots: List<Slot> get() = buildMenuSlots(anvilSlots)
        }
    }

    private fun buildMenuSlots(top: Array<McItemStack>): List<Slot> = buildList {
        for (i in top.indices) add(SimpleMenuSlot(i, top[i].toAgent(), false, i))
        for (inv in 0 until Inventory.INVENTORY_SIZE) {
            add(SimpleMenuSlot(top.size + inv, server.mcPlayer.inventory.getItem(inv).toAgent(), true, inv))
        }
    }

    fun handleAnvilClick(slotIndex: Int, type: ContainerInput) {
        if (slotIndex < 0) {
            anvilCarried = McItemStack.EMPTY
            return
        }
        if (slotIndex == 2) {
            completeAnvilOp()
            return
        }
        if (type == ContainerInput.QUICK_MOVE) {
            if (slotIndex in 0..1 && !anvilSlots[slotIndex].isEmpty) {
                server.mcPlayer.inventory.add(anvilSlots[slotIndex].copy())
                anvilSlots[slotIndex] = McItemStack.EMPTY
            }
            recomputeAnvil()
            return
        }
        pickupSwap(anvilSlots, slotIndex, 3, ::anvilCarried) { anvilCarried = it }
        recomputeAnvil()
    }

    fun closeAnvil() {
        returnInputs(anvilSlots)
        if (!anvilCarried.isEmpty) {
            server.mcPlayer.inventory.add(anvilCarried.copy())
            anvilCarried = McItemStack.EMPTY
        }
        anvilCost = 0
    }

    fun handleGlassBottleFill(): Boolean {
        val held = server.mcPlayer.inventory.getItem(server.mcPlayer.inventory.selectedSlot)
        if (held.isEmpty || held.item.toAgent() != BrewSupply.GLASS_BOTTLE) return false
        val pos = server.mcPlayer.blockPosition().toAgent()
        val water = BrewSupply.findNearbyWater(server.agent.body.level, pos, range = 5.0)
        if (water.isEmpty()) return false
        held.shrink(1)
        server.mcPlayer.inventory.add(MockSmpRound3.potion(Potions.WATER, splash = false))
        waterBottlesFilled++
        return true
    }

    fun handleNetherWartDrop(blockId: String): Boolean {
        if (blockId != "minecraft:nether_wart") return false
        server.giveItem(Items.NETHER_WART, 3)
        wartHarvested++
        return true
    }

    private fun completeMerchantTrade() {
        val offer = villagerOffers[activeVillagerId]?.getOrNull(selectedOfferIndex) ?: return
        if (offer.isOutOfStock || merchantSlots[2].isEmpty) return
        if (!merchantPaymentSatisfied(offer)) return
        server.mcPlayer.inventory.add(merchantSlots[2].copy())
        merchantSlots[0].shrink(offer.costA.count)
        if (merchantSlots[0].isEmpty) merchantSlots[0] = McItemStack.EMPTY
        if (!offer.costB.isEmpty) {
            merchantSlots[1].shrink(offer.costB.count)
            if (merchantSlots[1].isEmpty) merchantSlots[1] = McItemStack.EMPTY
        }
        offer.uses++
        villagerTradesCompleted++
        refreshMerchantResult()
    }

    private fun refreshMerchantResult() {
        val offer = villagerOffers[activeVillagerId]?.getOrNull(selectedOfferIndex)
        merchantSlots[2] = if (offer != null && !offer.isOutOfStock && merchantPaymentSatisfied(offer)) {
            offer.result.copy()
        } else {
            McItemStack.EMPTY
        }
    }

    private fun merchantPaymentSatisfied(offer: MockOffer): Boolean {
        val aOk = !merchantSlots[0].isEmpty &&
            merchantSlots[0].item == offer.costA.item &&
            merchantSlots[0].count >= offer.costA.count
        val bOk = offer.costB.isEmpty || (
            !merchantSlots[1].isEmpty &&
                merchantSlots[1].item == offer.costB.item &&
                merchantSlots[1].count >= offer.costB.count
            )
        return aOk && bOk
    }

    private fun returnMerchantInputs() = returnInputs(merchantSlots)

    private fun returnInputs(slots: Array<McItemStack>) {
        for (i in 0..1) {
            if (!slots[i].isEmpty) {
                server.mcPlayer.inventory.add(slots[i].copy())
                slots[i] = McItemStack.EMPTY
            }
        }
        slots[2] = McItemStack.EMPTY
    }

    private fun moveFromInventory(item: Item, count: Int): McItemStack? {
        var remaining = count
        var taken = 0
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = server.mcPlayer.inventory.getItem(slot)
            if (stack.isEmpty || stack.item.toAgent() != item) continue
            val delta = minOf(remaining, stack.count)
            stack.shrink(delta)
            remaining -= delta
            taken += delta
            if (remaining <= 0) break
        }
        return if (taken > 0) McItemStack(item.toMinecraft(), taken) else null
    }

    private fun recomputeAnvil() {
        val input = anvilSlots[0]
        val sac = anvilSlots[1]
        anvilSlots[2] = McItemStack.EMPTY
        anvilCost = 0
        if (input.isEmpty || sac.isEmpty) return
        val result = when {
            input.item.toAgent() == VillagerHall.ENCHANTED_BOOK && sac.item.toAgent() == VillagerHall.ENCHANTED_BOOK ->
                computeBookMerge(input, sac)
            !input.isDamageableItem -> null
            sac.item.toAgent() == VillagerHall.ENCHANTED_BOOK -> computeBookResult(input, sac)
            else -> computeRepairResult(input, sac)
        }
        if (result != null) {
            anvilSlots[2] = result.first
            anvilCost = result.second
        }
    }

    private fun computeBookMerge(bookA: McItemStack, bookB: McItemStack): Pair<McItemStack, Int>? {
        val storedA = bookA.get(DataComponents.STORED_ENCHANTMENTS) ?: return null
        val storedB = bookB.get(DataComponents.STORED_ENCHANTMENTS) ?: return null
        if (storedA.isEmpty || storedB.isEmpty) return null
        val merged = ItemEnchantments.Mutable(storedA)
        var improved = false
        for (entry in storedB.entrySet()) {
            val curLvl = storedA.getLevel(entry.key)
            val bLvl = entry.intValue
            val nextLvl = if (curLvl == bLvl) {
                (curLvl + 1).coerceAtMost(entry.key.value().maxLevel)
            } else {
                maxOf(curLvl, bLvl)
            }
            if (nextLvl > curLvl) {
                merged.set(entry.key, nextLvl)
                improved = true
            }
        }
        if (!improved) return null
        val out = McItemStack(VillagerHall.ENCHANTED_BOOK.toMinecraft(), 1)
        out.set(DataComponents.STORED_ENCHANTMENTS, merged.toImmutable())
        return out to 3
    }

    private fun computeBookResult(input: McItemStack, book: McItemStack): Pair<McItemStack, Int>? {
        val stored = book.get(DataComponents.STORED_ENCHANTMENTS) ?: return null
        if (stored.isEmpty) return null
        val existing = input.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY)
        val merged = ItemEnchantments.Mutable(existing)
        var improved = false
        for (entry in stored.entrySet()) {
            if (!AnvilUpgrade.isBookCompatibleWith(input.toAgent(), Enchantment.of(entry.key.registeredName))) continue
            val bookLvl = entry.intValue
            val curLvl = existing.getLevel(entry.key)
            val nextLvl = if (curLvl == bookLvl) {
                (curLvl + 1).coerceAtMost(entry.key.value().maxLevel)
            } else {
                maxOf(curLvl, bookLvl)
            }
            if (nextLvl > curLvl) {
                merged.set(entry.key, nextLvl)
                improved = true
            }
        }
        if (!improved) return null
        val out = input.copy()
        out.set(DataComponents.ENCHANTMENTS, merged.toImmutable())
        return out to 4
    }

    private fun computeRepairResult(input: McItemStack, sac: McItemStack): Pair<McItemStack, Int>? {
        if (input.damageValue <= 0) return null
        val maxDmg = input.maxDamage.coerceAtLeast(1)
        val sameGear = sac.item == input.item
        val repairMat = matchesRepairMaterial(input.item.toAgent(), sac.item.toAgent())
        if (!sameGear && !repairMat) return null
        val out = input.copy()
        out.damageValue = if (sameGear) {
            val sacRemaining = (maxDmg - sac.damageValue).coerceAtLeast(0)
            (input.damageValue - sacRemaining - maxDmg / 8).coerceAtLeast(0)
        } else {
            (input.damageValue - maxDmg / 4).coerceAtLeast(0)
        }
        return out to 3
    }

    private fun completeAnvilOp() {
        val out = anvilSlots[2]
        if (out.isEmpty || anvilCost <= 0) return
        if (!server.mcPlayer.isCreative && server.mcPlayer.experienceLevel < anvilCost) return
        if (!server.mcPlayer.isCreative) {
            server.mcPlayer.experienceLevel = (server.mcPlayer.experienceLevel - anvilCost).coerceAtLeast(0)
        }
        server.mcPlayer.inventory.add(out.copy())
        anvilSlots[0] = McItemStack.EMPTY
        anvilSlots[1].shrink(1)
        if (anvilSlots[1].isEmpty) anvilSlots[1] = McItemStack.EMPTY
        anvilSlots[2] = McItemStack.EMPTY
        anvilCost = 0
        anvilOpsCompleted++
    }

    private fun pickupSwap(
        top: Array<McItemStack>,
        slotIndex: Int,
        topSize: Int,
        getCarried: () -> McItemStack,
        setCarried: (McItemStack) -> Unit,
    ) {
        val carried = getCarried()
        val inTop = slotIndex in 0 until topSize
        val invSlot = slotIndex - topSize
        if (!inTop && invSlot !in 0 until Inventory.INVENTORY_SIZE) return
        val current = if (inTop) top[slotIndex] else server.mcPlayer.inventory.getItem(invSlot)
        val nextSlot = if (carried.isEmpty) McItemStack.EMPTY else carried.copy()
        val nextCarried = if (carried.isEmpty || !current.isEmpty) current.copy() else McItemStack.EMPTY
        if (inTop) top[slotIndex] = nextSlot else server.mcPlayer.inventory.setItem(invSlot, nextSlot)
        setCarried(nextCarried)
    }

    private fun matchesRepairMaterial(gear: Item, mat: Item): Boolean = when {
        gear.id.startsWith("minecraft:diamond_") -> mat == Items.DIAMOND
        gear.id.startsWith("minecraft:iron_") -> mat == Items.IRON_INGOT
        gear.id.startsWith("minecraft:netherite_") -> mat == Item.of("netherite_ingot")
        else -> false
    }

    private class SimpleMenuSlot(
        override val index: Int,
        override val item: ItemStack,
        override val isPlayerInventory: Boolean,
        override val containerSlot: Int,
    ) : Slot

    companion object {
        fun enchantedBook(
            level: TestLevel,
            vararg enchants: Pair<ResourceKey<McEnchantment>, Int>,
        ): McItemStack {
            val lookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
            val mutable = ItemEnchantments.Mutable(ItemEnchantments.EMPTY)
            for ((key, lvl) in enchants) mutable.set(lookup.getOrThrow(key), lvl)
            return McItemStack(VillagerHall.ENCHANTED_BOOK.toMinecraft(), 1).apply {
                set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable())
            }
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
