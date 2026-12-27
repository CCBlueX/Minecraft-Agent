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

import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.FairValueTracker
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.TradePlan
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.world.TagKey
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

/**
 * Autonomous operational restocking planner: chooses the cheapest affordable shop or auction listing to maintain
 * configurable minimum reserves of totems, ender pearls, golden apples, food, fuel, utility tools and gear upgrades.
 *
 * @agent gemini-4-neon
 */
internal object Restock {

    private val RESTOCK_FUELS: Set<Item> = setOf(
        Items.COAL,
        Items.CHARCOAL,
        Items.COAL_BLOCK,
        Items.BLAZE_ROD,
    )

    fun nextPurchase(
        inventory: Inventory,
        economy: Economy,
        reserveBalance: Double,
        options: RestockOptions,
        fairValue: FairValueTracker? = null,
    ): TradePlan.Buy? {
        val safeEconomy = filterOverpricedAuctions(economy, fairValue)
        if (options.enabled) {
            nextConsumableRestock(inventory, safeEconomy, reserveBalance, options)?.let { return it }
        }
        bestGearUpgrade(inventory, safeEconomy, reserveBalance)?.let { return it }
        if (options.enabled && options.restockTools) {
            nextToolRestock(inventory, safeEconomy, reserveBalance)?.let { return it }
        }
        return null
    }

    private fun filterOverpricedAuctions(economy: Economy, fairValue: FairValueTracker?): Economy {
        if (fairValue == null) return economy
        return object : Economy by economy {
            override val listings: List<Listing>
                get() = economy.listings.filter { listing ->
                    listing.source != ListingSource.AUCTION ||
                        (!fairValue.isListingOverpriced(listing, MAX_AUCTION_OVERPAY) &&
                            !fairValue.isSpoofSpike(listing.stack.item, listing.price / listing.stack.count))
                }
        }
    }

    private const val MAX_AUCTION_OVERPAY = 1.35

    private fun nextConsumableRestock(
        inventory: Inventory,
        economy: Economy,
        reserveBalance: Double,
        options: RestockOptions,
    ): TradePlan.Buy? {
        val rules = listOf(
            RestockRule(
                needed = options.minTotems > 0 && inventory.countItem(Items.TOTEM_OF_UNDYING) < options.minTotems,
                match = ItemMatch.of(Items.TOTEM_OF_UNDYING),
                reason = "totem restock",
            ),
            RestockRule(
                needed = options.minEnderPearls > 0 && inventory.countItem(Items.ENDER_PEARL) < options.minEnderPearls,
                match = ItemMatch.of(Items.ENDER_PEARL),
                reason = "pearl restock",
            ),
            RestockRule(
                needed = options.minGoldenApples > 0 && countGoldenApples(inventory) < options.minGoldenApples,
                match = ItemMatch { it.`is`(Items.GOLDEN_APPLE) || it.`is`(Items.ENCHANTED_GOLDEN_APPLE) },
                reason = "golden apple restock",
            ),
            RestockRule(
                needed = options.minFood > 0 && countPlainFood(inventory) < options.minFood,
                match = ItemMatch(Eat::isFood),
                reason = "food restock",
            ),
            RestockRule(
                needed = options.minFuel > 0 && countFuel(inventory) < options.minFuel,
                match = ItemMatch { !it.isEmpty && it.item in RESTOCK_FUELS },
                reason = "fuel restock",
            ),
        )
        return rules
            .asSequence()
            .filter { it.needed }
            .mapNotNull { Trading.bestPurchase(economy, it.match, reserveBalance, it.reason) }
            .firstOrNull()
    }

    private class RestockRule(val needed: Boolean, val match: ItemMatch, val reason: String)

    private fun nextToolRestock(
        inventory: Inventory,
        economy: Economy,
        reserveBalance: Double,
    ): TradePlan.Buy? {
        if (!hasTag(inventory, ItemTags.PICKAXES)) {
            Trading.bestPurchase(economy, ItemMatch { it.`is`(ItemTags.PICKAXES) }, reserveBalance, "pickaxe restock")
                ?.let { return it }
        }
        if (!hasTag(inventory, ItemTags.SWORDS)) {
            Trading.bestPurchase(economy, ItemMatch { it.`is`(ItemTags.SWORDS) }, reserveBalance, "sword restock")
                ?.let { return it }
        }
        if (!hasTag(inventory, ItemTags.AXES)) {
            Trading.bestPurchase(economy, ItemMatch { it.`is`(ItemTags.AXES) }, reserveBalance, "axe restock")
                ?.let { return it }
        }
        return null
    }

    private fun bestGearUpgrade(
        inventory: Inventory,
        economy: Economy,
        reserveBalance: Double,
    ): TradePlan.Buy? {
        val spendable = (economy.balance - reserveBalance).coerceAtLeast(0.0)
        if (spendable <= 0.0) return null
        val bestGear = economy.listings
            .asSequence()
            .filter { !it.secondaryCurrency && !it.stack.isEmpty && it.price > 0.0 && it.price <= spendable }
            .filter { GearScore.isUpgrade(inventory, it.stack) }
            .maxWithOrNull(
                compareBy<Listing> { maxOf(GearScore.weaponScore(it.stack), GearScore.armorScore(it.stack)) }
                    .thenByDescending { -it.price },
            )
        return bestGear?.let { TradePlan.Buy(it, "gear upgrade") }
    }

    private fun countGoldenApples(inventory: Inventory): Int =
        inventory.countItem(Items.GOLDEN_APPLE) + inventory.countItem(Items.ENCHANTED_GOLDEN_APPLE)

    private fun countPlainFood(inventory: Inventory): Int {
        var total = 0
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = inventory.getItem(slot)
            if (Eat.isFood(stack)) total += stack.count
        }
        return total
    }

    private fun countFuel(inventory: Inventory): Int {
        var total = 0
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = inventory.getItem(slot)
            if (!stack.isEmpty && stack.item in RESTOCK_FUELS) total += stack.count
        }
        return total
    }

    private fun hasTag(inventory: Inventory, tag: TagKey<Item>): Boolean =
        (0 until Inventory.INVENTORY_SIZE).any { inventory.getItem(it).`is`(tag) }
}
