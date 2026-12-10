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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.WayCost
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.skills.shop.Offer
import net.ccbluex.agent.skills.shop.Wish
import net.ccbluex.agent.skills.shop.Wishes
import net.ccbluex.agent.skills.shop.affords
import net.ccbluex.agent.skills.shop.money
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

private const val WOOL_STACK = 16
private const val RUSH_GEAR_SECONDS = 90

/**
 * Wool bought first thing after a respawn, before any activity takes the agent off the island.
 */
internal const val RESTOCK_WOOL = 2 * WOOL_STACK

private val WOOD = ItemMatch { it.`is`(ItemTags.PLANKS) || it.`is`(ItemTags.LOGS) }
private val END_STONE = ItemMatch.of(Items.END_STONE)

/**
 * The wish ladder for this agent, with its Bed Wars leanings; null without a shop to buy from.
 *
 * @agent claude-opus-5-5
 */
internal fun Activities.wishes(): Wishes? {
    val catalogue = agent.skills.shop?.catalogue ?: return null
    wishes?.takeIf { wishesFor === catalogue }?.let { return it }
    val leanings = agent.personality.copy(
        aggression = traits.aggression, greed = traits.greed, caution = traits.caution, patience = traits.patience,
    )
    return Wishes(catalogue, leanings, random).also {
        wishes = it
        wishesFor = catalogue
    }
}

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.nextWish(): Wish? =
    wishes()?.next(self.inventory, senses.matchSeconds) { ownGenerator(it) != null }

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.offer(wish: Wish): Offer? = wishes()?.offer(wish)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.affords(offer: Offer?): Boolean = self.inventory.affords(offer)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.has(wish: Wish): Boolean = Wishes.count(self.inventory, wish.owned) >= wish.amount

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.count(currency: Currency): Int = self.inventory.money(currency)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.count(match: ItemMatch): Int = Wishes.count(self.inventory, match)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.slotOf(match: ItemMatch): Int = self.inventory.slotOf(match)

/**
 * @agent claude-opus-5-5
 */
internal fun isWool(wish: Wish): Boolean = wish.owned === Wishes.WOOL

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.hasSword(): Boolean = has(Wishes.STONE_SWORD)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.hasIronSword(): Boolean = has(Wishes.IRON_SWORD)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.hasChainArmor(): Boolean = has(Wishes.CHAIN_ARMOR)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.wantedUpgrade(): Offer? = wishes()?.wantedUpgrade(ownGenerator(Currency.IRON) != null)

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.upgradeToBuy(): Offer? =
    wishes()?.upgradeToBuy(self.inventory, ownGenerator(Currency.IRON) != null)

/**
 * The blocks of a defence layer matching [fill].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.blocks(fill: Fill): ItemMatch = when (fill) {
    Fill.WOOL -> Wishes.WOOL
    Fill.WOOD -> WOOD
    Fill.END_STONE -> END_STONE
}

/**
 * The cheapest offer per block for [fill], an ingot weighed by how slowly a generator drops it.
 *
 * @agent claude-opus-5-5
 */
internal fun Activities.defenceOffer(fill: Fill): Offer? = agent.skills.shop?.catalogue?.items
    ?.filter { blocks(fill).matches(it.stack) }
    ?.minByOrNull { it.price * ironWorth(it.currency) / it.stack.count }

private fun ironWorth(currency: Currency): Double = when (currency) {
    Currency.IRON -> 1.0
    Currency.GOLD -> 4.0
    Currency.DIAMOND -> 32.0
    Currency.EMERALD -> 64.0
}

/**
 * What the agent's wishes still cost in [currency], with the blocks the bed defence lacks and its next upgrade.
 *
 * @agent claude-opus-5-5
 */
internal fun Activities.need(currency: Currency): Int {
    val wishes = wishes() ?: return 0
    var need = 0
    for (wish in wishes.ladder(self.inventory, senses.matchSeconds)) {
        if (has(wish)) continue
        val offer = offer(wish)
        if (offer != null && offer.currency == currency) need += cost(offer, wish.amount - count(wish.owned))
    }
    if (team.isBedAlive) {
        for ((fill, lacking) in plan.lacking(level)) {
            val blocks = blocks(fill)
            val missing = lacking - count(blocks)
            val offer = defenceOffer(fill)
            if (missing > 0 && offer != null && offer.currency == currency) need += cost(offer, missing)
        }
    }
    val upgrade = wantedUpgrade()
    if (upgrade != null && upgrade.currency == currency) need += upgrade.price
    return need
}

private fun cost(offer: Offer, items: Int): Int {
    val amount = offer.stack.count.coerceAtLeast(1)
    return offer.price * maxOf(1, (items + amount - 1) / amount)
}

/**
 * Gets the rush kit on the island: wool for the bridge, a pickaxe for a covered bed, a sword and armor once the
 * opening rush is over, and whatever extra it can pay for; false once it has all of it.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Activities.kitUp(target: BedWarsTeam): Boolean {
    val wool = Wishes.wool(rushWool(target), 0.0)
    if (!has(wool) && obtain(wool)) return true
    val bed = target.bed
    if (bed != null && threats.isCovered(self, bed) && !has(Wishes.PICK) && obtain(Wishes.PICK)) return true
    val wishes = wishes() ?: return false
    if (senses.matchSeconds > RUSH_GEAR_SECONDS) {
        for (needed in listOf(Wishes.STONE_SWORD, Wishes.CHAIN_ARMOR)) {
            if (!has(needed) && obtain(wishes.best(self.inventory, needed))) return true
        }
    }
    for (extra in listOf(Wishes.STONE_SWORD, Wishes.CHAIN_ARMOR, Wishes.SHEARS)) {
        val wanted = wishes.best(self.inventory, extra)
        val offer = offer(wanted)
        if (!has(wanted) && offer != null && affords(offer)) {
            shop(wanted, offer)
            return true
        }
    }
    return false
}

/**
 * Wool for the bridge from home to [target] and some to spare, in stacks of 16, never under two stacks so Clutch
 * keeps blocks for a knock-off; the bridge counted on the straight way from the home spawn.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.rushWool(target: BedWarsTeam): Int {
    val bed = target.bed?.let(Vec3::atCenterOf) ?: target.spawn
    if (bed == Vec3.ZERO) return RESTOCK_WOOL
    if (target.name != rushWoolFor || target.bed != rushWoolBed) {
        rushWoolFor = target.name
        rushWoolBed = target.bed
        val blocks = WayCost.of(terrain(), team.spawn, bed).bridgeBlocks + 8 + (traits.aggression * 16).toInt()
        rushWool = ((blocks + WOOL_STACK - 1) / WOOL_STACK * WOOL_STACK).coerceIn(RESTOCK_WOOL, 4 * WOOL_STACK)
    }
    return rushWool
}

/**
 * Gets [RESTOCK_WOOL] wool after a respawn, gathering for it at the own generator for up to 20 s.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Activities.restock() {
    val wool = Wishes.wool(RESTOCK_WOOL, 0.0)
    val until = tick + 400
    while (tick < until && isOnIsland() && !has(wool) && obtain(wool)) waitTicks(1)
    if (has(wool) || !isOnIsland() || tick >= until || offer(wool) == null) {
        restocking = false
    }
}
