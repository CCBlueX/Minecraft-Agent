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
import net.ccbluex.agent.skills.count
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.isGoldenApple
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

private val FUELS = ItemMatch.of(Items.COAL, Items.CHARCOAL, Items.COAL_BLOCK, Items.BLAZE_ROD)
private val TOOLS = listOf(ItemTags.PICKAXES, ItemTags.SWORDS, ItemTags.AXES).map { ItemMatch.tag(it) }

/**
 * @agent claude-opus-5-6
 */
internal fun Session.affordableListings(): List<Listing> {
    val economy = economy ?: return emptyList()
    return economy.listings.filter { it.isBuyable && it.price <= options.economy.spendable(economy) }
}

/**
 * What to buy next: supplies that ran low, then better gear, then tools that are missing.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.nextPurchase(): Listing? {
    val inventory = agent.body.player.inventory
    val offers = affordableListings().filter { !trader.fairValue.isOverpriced(it, 1.35) }
    fun cheapest(match: ItemMatch) = offers.filter { match.matches(it.stack) }
        .minWithOrNull(compareBy({ it.unitPrice }, { it.price }))

    return supplyMinimums()
        .filter { (match, minimum) -> inventory.count(match) < minimum }
        .firstNotNullOfOrNull { (match, _) -> cheapest(match) }
        ?: offers.filter { GearScore.isUpgrade(inventory, it.stack) }.maxWithOrNull(
            compareBy({ maxOf(GearScore.weaponScore(it.stack), GearScore.armorScore(it.stack)) }, { -it.price }),
        )
        ?: TOOLS.filter { options.restock.restockTools && inventory.slotOf(it) < 0 }.firstNotNullOfOrNull(::cheapest)
}

private fun Session.supplyMinimums(): List<Pair<ItemMatch, Int>> {
    val restock = options.restock
    val party = config.party
    val isStockingTeam = role == Role.TRADER && bases.teamChest != null && !team.isChestStocked
    val keepsTotems = options.mode == Mode.LIFESTEAL && restock != RestockOptions.NONE
    fun withTeam(own: Int, kept: Int, shared: Int) = if (isStockingTeam) maxOf(own, kept + shared) else own

    val totems = if (keepsTotems) maxOf(restock.minTotems, 2) else restock.minTotems
    return listOf(
        ItemMatch.of(Items.TOTEM_OF_UNDYING) to withTeam(totems, 1, party.sharedTotems),
        ItemMatch.of(Items.ENDER_PEARL) to withTeam(restock.minEnderPearls, 2, party.sharedEnderPearls),
        ItemMatch { it.isGoldenApple } to restock.minGoldenApples,
        ItemMatch { Eat.isFood(it) } to restock.minFood,
        FUELS to withTeam(restock.minFuel, 4, party.sharedFuel),
    )
}
