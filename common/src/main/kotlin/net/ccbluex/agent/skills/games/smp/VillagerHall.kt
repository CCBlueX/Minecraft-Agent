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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.clearCarried
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.MerchantMenu
import net.ccbluex.agent.world.MerchantOffer
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Autonomous SMP villager trading-hall operator: converts farmed sticks, paper, pumpkins, melons and crops into
 * emeralds and purchases discounted Mending, Protection, Unbreaking, Looting and Sharpness enchanted books plus
 * diamond gear far below `/ah` market prices.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object VillagerHall {

    @JvmField
    public val ENCHANTED_BOOK: Item = Item.of("enchanted_book")

    @JvmField
    public val BOOK: Item = Item.of("book")

    @JvmField
    public val MELON_BLOCK: Item = Item.of("melon")

    @JvmField
    public val FARM_TRADE_INPUTS: Set<Item> = setOf(
        Items.STICK, Items.PAPER, Items.PUMPKIN, MELON_BLOCK, Items.WHEAT,
        Items.CARROT, Items.POTATO, Items.COAL, Items.IRON_INGOT, Items.DRIED_KELP_BLOCK,
    )

    private val DIAMOND_GEAR: Set<Item> = setOf(
        Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS,
        Items.DIAMOND_BOOTS, Items.DIAMOND_SWORD, Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE,
    )

    private const val PAYMENT1_SLOT = 0
    private const val PAYMENT2_SLOT = 1
    private const val RESULT_SLOT = 2
    private const val DEFAULT_BOOK_MARKET_VALUE = 3_500.0
    private const val DEFAULT_GEAR_MARKET_VALUE = 3_000.0
    private const val DEFAULT_EMERALD_UNIT_COST = 15.0
    private const val MAX_BOOKS_PER_ENCHANTMENT = 4
    private const val DUPLICATE_BOOK_EMERALD_RESERVE = 32
    private const val OPEN_TIMEOUT_TICKS = 24

    /**
     * Locates alive villager entities around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbyVillagers(level: Level, center: BlockPos, range: Double = 16.0): List<Entity> {
        val origin = Vec3.atCenterOf(center)
        val box = AABB(
            origin.x - range, origin.y - 6.0, origin.z - range,
            origin.x + range, origin.y + 6.0, origin.z + range,
        )
        val maxSqr = range * range
        return level.getEntities(null, box) { it.isAlive && it.typeId == "minecraft:villager" }
            .filter { it.distanceToSqr(origin) <= maxSqr }
            .sortedBy { it.distanceToSqr(origin) }
    }

    /**
     * Whether [player] is within range of at least one villager and carries farm trade inputs or emeralds to trade.
     */
    @JvmStatic
    @JvmOverloads
    public fun canTrade(
        player: Player,
        level: Level,
        center: BlockPos = player.blockPosition(),
        options: VillagerOptions = VillagerOptions(enabled = true),
    ): Boolean {
        if (!options.enabled) return false
        if (findNearbyVillagers(level, center, options.range).isEmpty()) return false
        val inv = player.inventory
        if (inv.countItem(Items.EMERALD) > 0) return true
        return FARM_TRADE_INPUTS.any { inv.countItem(it) > 0 }
    }

    /**
     * Evaluates [offers] against [player]'s current inventory, worn gear and optional [economy], returning the
     * highest-value executable [VillagerTradeChoice] or null when none qualifies.
     */
    @JvmStatic
    @JvmOverloads
    public fun selectBestTrade(
        offers: List<MerchantOffer>,
        player: Player,
        economy: Economy? = null,
        options: VillagerOptions = VillagerOptions(enabled = true),
    ): VillagerTradeChoice? {
        if (!options.enabled || offers.isEmpty()) return null
        val inv = player.inventory
        val choices = ArrayList<VillagerTradeChoice>()
        for ((index, offer) in offers.withIndex()) {
            if (offer.isOutOfStock || offer.costA.isEmpty || offer.result.isEmpty) continue
            if (!canAffordOffer(inv, offer)) continue
            classifyOffer(index, offer, player, economy, options)?.let { choices += it }
        }
        return choices.minWithOrNull(
            compareBy<VillagerTradeChoice> { priorityOf(it.kind) }
                .thenBy { ownedBookCopiesForChoice(inv, offers, it, options) }
                .thenByDescending { it.estimatedMarketValue - it.emeraldCost * DEFAULT_EMERALD_UNIT_COST }
                .thenBy { it.emeraldCost },
        )
    }

    private fun ownedBookCopiesForChoice(
        inv: Inventory,
        offers: List<MerchantOffer>,
        choice: VillagerTradeChoice,
        options: VillagerOptions,
    ): Int {
        if (choice.kind != VillagerTradeKind.EMERALD_TO_BOOK) return 0
        val offer = offers.getOrNull(choice.offerIndex) ?: return 0
        val wanted = offer.result.storedEnchantments.keys.firstOrNull { it in options.targetEnchantments } ?: return 0
        return carriedBooksFor(inv, wanted)
    }

    /**
     * Visits nearby villagers within [options] range, trades farmed commodities into emeralds, and buys discounted
     * enchanted books and diamond gear while tracking savings against [economy] market prices.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun tradeWithHall(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        economy: Economy? = null,
        options: VillagerOptions = VillagerOptions(enabled = true),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): VillagerHallResult {
        if (!options.enabled || abort.asBoolean || senses.isCombatTagged) return VillagerHallResult()
        val villagers = findNearbyVillagers(agent.body.level, center, options.range)
        if (villagers.isEmpty()) return VillagerHallResult()
        var emeralds = 0
        var books = 0
        var gear = 0
        var totalTrades = 0
        var totalSavings = 0.0
        for (villager in villagers) {
            if (totalTrades >= options.maxTradesPerPass || abort.asBoolean || senses.isCombatTagged) break
            val menu = openMerchant(agent, villager, abort) ?: continue
            val remaining = options.maxTradesPerPass - totalTrades
            val pass = tradeInOpenMerchant(agent, menu, economy, options, remaining, abort)
            emeralds += pass.emeraldsEarned
            books += pass.booksBought
            gear += pass.gearBought
            totalTrades += pass.tradesExecuted
            totalSavings += pass.estimatedMarketSavings
        }
        return VillagerHallResult(emeralds, books, gear, totalTrades, totalSavings)
    }

    private suspend fun openMerchant(agent: Agent, villager: Entity, abort: BooleanSupplier): MerchantMenu? {
        if (agent.body.player.position().distanceTo(villager.position()) > 2.8) {
            agent.goTo(villager.position(), 2.6)
        }
        if (agent.body.player.position().distanceTo(villager.position()) > 4.2) return null
        agent.standStill()
        if (agent.body.containerMenu != null) agent.body.closeContainer()
        val targetRot = ViewRotation.fromVector(villager.eyePosition.subtract(agent.body.player.eyePosition))
        agent.body.look(targetRot, LookPurpose.AIM)
        waitTicks(1)
        agent.body.interact(villager, InteractionHand.MAIN_HAND)
        val timedOut = tickConditional(OPEN_TIMEOUT_TICKS) {
            agent.takeMovement()
            abort.asBoolean || agent.body.containerMenu is MerchantMenu
        }
        if (timedOut) return null
        waitTicks(1)
        return agent.body.containerMenu as? MerchantMenu
    }

    private suspend fun tradeInOpenMerchant(
        agent: Agent,
        menu: MerchantMenu,
        economy: Economy?,
        options: VillagerOptions,
        budget: Int,
        abort: BooleanSupplier,
    ): VillagerHallResult {
        var emeralds = 0
        var books = 0
        var gear = 0
        var executed = 0
        var savings = 0.0
        try {
            while (executed < budget && !abort.asBoolean && agent.body.containerMenu === menu) {
                val choice = selectBestTrade(menu.offers, agent.body.player, economy, options) ?: break
                val offer = menu.offers.getOrNull(choice.offerIndex) ?: break
                val gained = executeSingleTrade(agent, menu, choice.offerIndex, offer)
                if (gained <= 0) break
                executed++
                when (choice.kind) {
                    VillagerTradeKind.FARM_TO_EMERALD -> emeralds += gained
                    VillagerTradeKind.EMERALD_TO_BOOK -> {
                        books += gained
                        savings += (choice.estimatedMarketValue - choice.emeraldCost * DEFAULT_EMERALD_UNIT_COST)
                            .coerceAtLeast(0.0)
                    }
                    VillagerTradeKind.EMERALD_TO_GEAR -> {
                        gear += gained
                        savings += (choice.estimatedMarketValue - choice.emeraldCost * DEFAULT_EMERALD_UNIT_COST)
                            .coerceAtLeast(0.0)
                    }
                }
            }
        } finally {
            agent.clearCarried(menu)
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return VillagerHallResult(emeralds, books, gear, executed, savings)
    }

    private suspend fun executeSingleTrade(
        agent: Agent,
        menu: MerchantMenu,
        offerIndex: Int,
        offer: MerchantOffer,
    ): Int {
        val inv = agent.body.player.inventory
        val before = inv.countItem(offer.result.item)
        agent.body.selectMerchantTrade(offerIndex)
        waitTicks(2)
        if (menu.slots.getOrNull(RESULT_SLOT)?.item?.isEmpty != false) {
            loadPaymentFallback(agent, menu, offer)
            waitTicks(2)
        }
        val resultSlot = menu.slots.getOrNull(RESULT_SLOT) ?: return 0
        if (resultSlot.item.isEmpty) return 0
        agent.body.clickContainer(RESULT_SLOT, 0, ContainerInput.QUICK_MOVE)
        waitTicks(2)
        return (inv.countItem(offer.result.item) - before).coerceAtLeast(0)
    }

    private fun loadPaymentFallback(agent: Agent, menu: MerchantMenu, offer: MerchantOffer) {
        if (menu.slots.getOrNull(PAYMENT1_SLOT)?.item?.isEmpty == true) {
            moveItemToPaymentSlot(agent, menu, offer.costA.item, PAYMENT1_SLOT)
        }
        if (!offer.costB.isEmpty && menu.slots.getOrNull(PAYMENT2_SLOT)?.item?.isEmpty == true) {
            moveItemToPaymentSlot(agent, menu, offer.costB.item, PAYMENT2_SLOT)
        }
    }

    private fun moveItemToPaymentSlot(agent: Agent, menu: MerchantMenu, item: Item, targetSlot: Int) {
        val src = menu.slots.firstOrNull {
            it.isPlayerInventory && it.containerSlot < Inventory.INVENTORY_SIZE && it.item.`is`(item)
        } ?: return
        agent.body.clickContainer(src.index, 0, ContainerInput.PICKUP)
        agent.body.clickContainer(targetSlot, 0, ContainerInput.PICKUP)
        if (!menu.carried.isEmpty) agent.body.clickContainer(src.index, 0, ContainerInput.PICKUP)
    }

    private fun classifyOffer(
        index: Int,
        offer: MerchantOffer,
        player: Player,
        economy: Economy?,
        options: VillagerOptions,
    ): VillagerTradeChoice? {
        if (offer.result.`is`(Items.EMERALD) && offer.costB.isEmpty && offer.costA.item in FARM_TRADE_INPUTS) {
            val emVal = marketUnitPrice(economy, Items.EMERALD, DEFAULT_EMERALD_UNIT_COST) * offer.result.count
            return VillagerTradeChoice(
                index, VillagerTradeKind.FARM_TO_EMERALD, offer.costA.item, offer.costA.count,
                offer.result.item, offer.result.count, 0, emVal,
            )
        }
        val emeraldCost = emeraldCostOf(offer)?.takeIf { it <= options.maxEmeraldCost } ?: return null
        return when {
            offer.result.`is`(ENCHANTED_BOOK) ->
                classifyBookOffer(index, offer, emeraldCost, player, economy, options)
            options.buyDiamondGear && offer.result.item in DIAMOND_GEAR ->
                classifyGearOffer(index, offer, emeraldCost, player, economy)
            else -> null
        }
    }

    private fun classifyBookOffer(
        index: Int,
        offer: MerchantOffer,
        emeraldCost: Int,
        player: Player,
        economy: Economy?,
        options: VillagerOptions,
    ): VillagerTradeChoice? {
        val wanted = offer.result.storedEnchantments.keys.firstOrNull { it in options.targetEnchantments }
            ?: return null
        val owned = carriedBooksFor(player.inventory, wanted)
        if (owned >= MAX_BOOKS_PER_ENCHANTMENT) return null
        if (owned > 0 && player.inventory.countItem(Items.EMERALD) < emeraldCost + DUPLICATE_BOOK_EMERALD_RESERVE) {
            return null
        }
        val marketVal = marketBookPrice(economy, wanted)
        return VillagerTradeChoice(
            index, VillagerTradeKind.EMERALD_TO_BOOK, Items.EMERALD, emeraldCost,
            ENCHANTED_BOOK, offer.result.count, emeraldCost, marketVal,
        )
    }

    private fun classifyGearOffer(
        index: Int,
        offer: MerchantOffer,
        emeraldCost: Int,
        player: Player,
        economy: Economy?,
    ): VillagerTradeChoice? {
        val armorSlot = GearScore.armorSlot(offer.result)
        val needed = if (armorSlot != null) {
            val worn = player.getItemBySlot(armorSlot)
            player.inventory.countItem(offer.result.item) == 0 &&
                (worn.isEmpty || GearScore.armorScore(offer.result) > GearScore.armorScore(worn))
        } else {
            player.inventory.countItem(offer.result.item) == 0
        }
        if (!needed) return null
        val marketVal = marketUnitPrice(economy, offer.result.item, DEFAULT_GEAR_MARKET_VALUE)
        return VillagerTradeChoice(
            index, VillagerTradeKind.EMERALD_TO_GEAR, Items.EMERALD, emeraldCost,
            offer.result.item, offer.result.count, emeraldCost, marketVal,
        )
    }

    private fun canAffordOffer(inv: Inventory, offer: MerchantOffer): Boolean {
        if (inv.countItem(offer.costA.item) < offer.costA.count) return false
        if (offer.costB.isEmpty) return true
        val required = if (offer.costA.item == offer.costB.item) {
            offer.costA.count + offer.costB.count
        } else {
            offer.costB.count
        }
        return inv.countItem(offer.costB.item) >= required
    }

    private fun emeraldCostOf(offer: MerchantOffer): Int? = when {
        offer.costA.`is`(Items.EMERALD) -> offer.costA.count
        offer.costB.`is`(Items.EMERALD) -> offer.costB.count
        else -> null
    }

    private fun carriedBooksFor(inv: Inventory, ench: Enchantment): Int = (0 until Inventory.INVENTORY_SIZE).count {
        val s = inv.getItem(it)
        s.`is`(ENCHANTED_BOOK) && ench in s.storedEnchantments
    }

    private fun marketBookPrice(economy: Economy?, ench: Enchantment): Double = economy?.listings
        ?.filter { !it.secondaryCurrency && it.stack.`is`(ENCHANTED_BOOK) && ench in it.stack.storedEnchantments }
        ?.minOfOrNull { it.price / it.stack.count.coerceAtLeast(1) }
        ?: DEFAULT_BOOK_MARKET_VALUE

    private fun marketUnitPrice(economy: Economy?, item: Item, fallback: Double): Double {
        if (economy == null) return fallback
        val ah = economy.listings
            .filter { !it.secondaryCurrency && it.stack.`is`(item) && it.price > 0.0 }
            .minOfOrNull { it.price / it.stack.count.coerceAtLeast(1) }
        return ah ?: Trading.directUnitPrice(economy, item).takeIf { it > 0.0 } ?: fallback
    }

    private fun priorityOf(kind: VillagerTradeKind): Int = when (kind) {
        VillagerTradeKind.EMERALD_TO_BOOK -> 0
        VillagerTradeKind.EMERALD_TO_GEAR -> 1
        VillagerTradeKind.FARM_TO_EMERALD -> 2
    }
}
