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
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.world.MerchantOffer
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * Category of villager trade executed by [VillagerHall].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class VillagerTradeKind {
    FARM_TO_EMERALD,
    EMERALD_TO_BOOK,
    EMERALD_TO_GEAR,
}

/**
 * Controls autonomous SMP villager trading hall loops: converting farmed crops/sticks/paper into emeralds and
 * purchasing discounted enchanted books and diamond gear below `/ah` market prices.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillagerOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val range: Double = 16.0,
    public val maxEmeraldCost: Int = 32,
    public val targetEnchantments: Set<Enchantment> = DEFAULT_TARGET_ENCHANTMENTS,
    public val buyDiamondGear: Boolean = true,
    public val maxTradesPerPass: Int = 12,
    public val retryCooldownTicks: Int = 60,
    public val restockBackoffTicks: Long = 2_400L,
) {
    public companion object {
        @JvmField
        public val DEFAULT_TARGET_ENCHANTMENTS: Set<Enchantment> = setOf(
            Enchantment.of("mending"),
            Enchantment.of("protection"),
            Enchantment.of("unbreaking"),
            Enchantment.of("looting"),
            Enchantment.of("sharpness"),
        )

        @JvmField
        public val DISABLED: VillagerOptions = VillagerOptions(enabled = false)
    }
}

/**
 * Ranked actionable villager trade selected by [VillagerHall.selectBestTrade].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillagerTradeChoice @JvmOverloads constructor(
    public val offerIndex: Int,
    public val kind: VillagerTradeKind,
    public val inputItem: Item,
    public val inputCount: Int,
    public val outputItem: Item,
    public val outputCount: Int,
    public val emeraldCost: Int = 0,
    public val estimatedMarketValue: Double = 0.0,
)

/**
 * Summary of one autonomous [VillagerHall.tradeWithHall] pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillagerHallResult @JvmOverloads constructor(
    public val emeraldsEarned: Int = 0,
    public val booksBought: Int = 0,
    public val gearBought: Int = 0,
    public val tradesExecuted: Int = 0,
    public val estimatedMarketSavings: Double = 0.0,
    public val villagersSkippedDepleted: Int = 0,
) {
    /**
     * Whether at least one villager trade completed.
     */
    public val didTrade: Boolean
        get() = tradesExecuted > 0
}

/**
 * Tracks per-villager out-of-stock backoff windows by entity id so [VillagerHall] skips depleted villagers until
 * they restock instead of wasting walk and interaction ticks.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class VillagerRestockTracker {

    private val depletedUntil = HashMap<Int, Long>()

    /**
     * Total number of times a depleted villager was skipped without walking or interacting.
     */
    public var skippedCount: Int = 0
        private set

    /**
     * Number of villagers currently tracked in a restock backoff window.
     */
    public val trackedCount: Int
        get() = depletedUntil.size

    /**
     * Marks villager [entityId] as out of stock until `nowTicks + backoffTicks`.
     */
    public fun markDepleted(entityId: Int, nowTicks: Long, backoffTicks: Long) {
        if (backoffTicks <= 0L) return
        depletedUntil[entityId] = nowTicks + backoffTicks
    }

    /**
     * Whether villager [entityId] is still inside its restock backoff window at [nowTicks].
     */
    public fun isDepleted(entityId: Int, nowTicks: Long): Boolean {
        val until = depletedUntil[entityId] ?: return false
        if (nowTicks >= until) {
            depletedUntil.remove(entityId)
            return false
        }
        return true
    }

    /**
     * Records a skipped visit to an already-depleted villager.
     */
    public fun recordSkipped() {
        skippedCount++
    }

    /**
     * Purges expired backoff windows at [nowTicks].
     */
    public fun clearExpired(nowTicks: Long) {
        depletedUntil.entries.removeIf { nowTicks >= it.value }
    }

    /**
     * Clears all tracked villager backoff entries.
     */
    public fun clear() {
        depletedUntil.clear()
    }
}

/**
 * Pure offer ranking and market-value estimation helpers backing [VillagerHall.selectBestTrade].
 *
 * @agent gemini-4-neon
 */
internal object VillagerOfferScorer {

    const val DEFAULT_EMERALD_UNIT_COST = 15.0
    private const val DEFAULT_BOOK_MARKET_VALUE = 3_500.0
    private const val DEFAULT_GEAR_MARKET_VALUE = 3_000.0
    private const val MAX_BOOKS_PER_ENCHANTMENT = 4
    private const val DUPLICATE_BOOK_EMERALD_RESERVE = 32

    private val DIAMOND_GEAR: Set<Item> = setOf(
        Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS,
        Items.DIAMOND_BOOTS, Items.DIAMOND_SWORD, Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE,
    )

    fun selectBest(
        offers: List<MerchantOffer>,
        player: Player,
        economy: Economy?,
        options: VillagerOptions,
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

    private fun classifyOffer(
        index: Int,
        offer: MerchantOffer,
        player: Player,
        economy: Economy?,
        options: VillagerOptions,
    ): VillagerTradeChoice? {
        if (offer.result.`is`(Items.EMERALD) &&
            offer.costB.isEmpty &&
            offer.costA.item in VillagerHall.FARM_TRADE_INPUTS
        ) {
            val emVal = marketUnitPrice(economy, Items.EMERALD, DEFAULT_EMERALD_UNIT_COST) * offer.result.count
            return VillagerTradeChoice(
                index, VillagerTradeKind.FARM_TO_EMERALD, offer.costA.item, offer.costA.count,
                offer.result.item, offer.result.count, 0, emVal,
            )
        }
        val emeraldCost = emeraldCostOf(offer) ?: return null
        if (emeraldCost > options.maxEmeraldCost) return null
        if (offer.result.`is`(VillagerHall.ENCHANTED_BOOK)) {
            return classifyBookOffer(index, offer, emeraldCost, player, economy, options)
        }
        return if (options.buyDiamondGear && offer.result.item in DIAMOND_GEAR) {
            classifyGearOffer(index, offer, emeraldCost, player, economy)
        } else {
            null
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
            VillagerHall.ENCHANTED_BOOK, offer.result.count, emeraldCost, marketVal,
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
        if (!offer.costB.isEmpty) {
            val same = offer.costA.item == offer.costB.item
            val required = if (same) offer.costA.count + offer.costB.count else offer.costB.count
            if (inv.countItem(offer.costB.item) < required) return false
        }
        return true
    }

    private fun emeraldCostOf(offer: MerchantOffer): Int? = when {
        offer.costA.`is`(Items.EMERALD) -> offer.costA.count
        offer.costB.`is`(Items.EMERALD) -> offer.costB.count
        else -> null
    }

    private fun carriedBooksFor(inv: Inventory, ench: Enchantment): Int = (0 until Inventory.INVENTORY_SIZE).count {
        val s = inv.getItem(it)
        s.`is`(VillagerHall.ENCHANTED_BOOK) && ench in s.storedEnchantments
    }

    private fun marketBookPrice(economy: Economy?, ench: Enchantment): Double {
        if (economy == null) return DEFAULT_BOOK_MARKET_VALUE
        val listing = economy.listings
            .filter {
                !it.secondaryCurrency && it.stack.`is`(VillagerHall.ENCHANTED_BOOK) &&
                    ench in it.stack.storedEnchantments
            }
            .minOfOrNull { it.price / it.stack.count.coerceAtLeast(1) }
        return listing ?: DEFAULT_BOOK_MARKET_VALUE
    }

    private fun marketUnitPrice(economy: Economy?, item: Item, fallback: Double): Double {
        if (economy == null) return fallback
        val ah = economy.listings
            .filter { !it.secondaryCurrency && it.stack.`is`(item) && it.price > 0.0 }
            .minOfOrNull { it.price / it.stack.count.coerceAtLeast(1) }
        val direct = Trading.directUnitPrice(economy, item)
        return ah ?: direct.takeIf { it > 0.0 } ?: fallback
    }

    private fun priorityOf(kind: VillagerTradeKind): Int = when (kind) {
        VillagerTradeKind.EMERALD_TO_BOOK -> 0
        VillagerTradeKind.EMERALD_TO_GEAR -> 1
        VillagerTradeKind.FARM_TO_EMERALD -> 2
    }
}
