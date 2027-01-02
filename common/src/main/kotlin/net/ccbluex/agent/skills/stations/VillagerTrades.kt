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

package net.ccbluex.agent.skills.stations

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.MerchantMenu
import net.ccbluex.agent.world.MerchantOffer
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.function.BooleanSupplier

/**
 * Trades with the villagers nearby: buys books of [targetEnchantments] and missing diamond gear for at most
 * [maxEmeraldCost] emeralds, and sells farm goods for more. [economy] tells which of them are worth the most. A
 * villager that is sold out is left alone for [restockBackoffTicks], by every bot that shares this station.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class VillagerTrades @JvmOverloads constructor(
    private val economy: Economy? = null,
    private val range: Double = 16.0,
    private val maxEmeraldCost: Int = 32,
    private val targetEnchantments: Set<Enchantment> = TARGET_ENCHANTMENTS,
    private val buyDiamondGear: Boolean = true,
    private val maxTradesPerPass: Int = 12,
    private val restockBackoffTicks: Int = 2_400,
) : Station {
    override val name: String = "VillagerTrades"

    private val depletedAt = ConcurrentHashMap<UUID, Int>()

    override fun canUse(agent: Agent, center: BlockPos): Boolean =
        agent.body.player.inventory.stacks.any { it.`is`(Items.EMERALD) || it.item in FARM_GOODS } &&
            villagers(agent.body.level, center).isNotEmpty()

    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        var trades = 0
        for (villager in villagers(agent.body.level, center)) {
            if (trades >= maxTradesPerPass || abort.asBoolean) break
            val menu = agent.openMerchant(villager, abort) ?: continue
            val station = StationMenu(agent, menu, abort)
            try {
                trades += station.trade(agent.body.player, maxTradesPerPass - trades)
                val isSoldOut = menu.offers.any { it.isOutOfStock }
                if (isSoldOut && bestTrade(menu.offers, agent.body.player) == null) {
                    depletedAt[villager.uuid] = villager.tickCount
                }
            } finally {
                station.close(inputs = 2)
            }
        }
        return trades
    }

    private suspend fun StationMenu<MerchantMenu>.trade(player: Player, limit: Int): Int {
        var trades = 0
        while (trades < limit && isOpen) {
            val trade = bestTrade(menu.offers, player) ?: break
            if (!execute(trade, player.inventory)) break
            trades++
        }
        return trades
    }

    private fun villagers(level: Level, center: BlockPos): List<Entity> {
        val origin = Vec3.atCenterOf(center)
        return level.getEntities(null, AABB(center).inflate(range, 6.0, range)) {
            it.isAlive && it.typeId == "minecraft:villager" && it.distanceToSqr(origin) <= range * range &&
                !isDepleted(it)
        }.sortedBy { it.distanceToSqr(origin) }
    }

    private fun isDepleted(villager: Entity): Boolean {
        val since = depletedAt[villager.uuid] ?: return false
        if (villager.tickCount - since in 0 until restockBackoffTicks) return true
        depletedAt.remove(villager.uuid)
        return false
    }

    private fun bestTrade(offers: List<MerchantOffer>, player: Player): Trade? =
        offers.mapIndexedNotNull { index, offer -> tradeFor(index, offer, player) }.minWithOrNull(
            compareBy(Trade::kind, Trade::owned, { it.emeralds * EMERALD_PRICE - it.value }, Trade::emeralds),
        )

    private fun tradeFor(index: Int, offer: MerchantOffer, player: Player): Trade? {
        val costs = listOf(offer.costA, offer.costB).filter { !it.isEmpty }
        val result = offer.result
        if (offer.isOutOfStock || offer.costA.isEmpty || result.isEmpty) return null
        val canPay = costs.groupBy { it.item }.all { (item, stacks) ->
            player.inventory.countItem(item) >= stacks.sumOf { it.count }
        }
        if (!canPay) return null
        if (result.`is`(Items.EMERALD) && costs.size == 1 && offer.costA.item in FARM_GOODS) {
            return Trade(index, offer, Trade.Kind.FARM_GOODS, result.count * price(result.item, EMERALD_PRICE))
        }
        val emeralds = costs.firstOrNull { it.`is`(Items.EMERALD) }?.count ?: return null
        return when {
            emeralds > maxEmeraldCost -> null
            result.`is`(Items.ENCHANTED_BOOK) -> bookTrade(index, offer, emeralds, player)
            buyDiamondGear && result.item in DIAMOND_GEAR && isNeeded(result, player) ->
                Trade(index, offer, Trade.Kind.GEAR, price(result.item, GEAR_PRICE), emeralds)
            else -> null
        }
    }

    private fun bookTrade(index: Int, offer: MerchantOffer, emeralds: Int, player: Player): Trade? {
        val wanted = offer.result.storedEnchantments.keys.firstOrNull { it in targetEnchantments } ?: return null
        val inventory = player.inventory
        val owned = inventory.stacks.count { it.`is`(Items.ENCHANTED_BOOK) && wanted in it.storedEnchantments }
        if (owned >= MAX_COPIES) return null
        if (owned > 0 && inventory.countItem(Items.EMERALD) < emeralds + EMERALD_RESERVE) return null
        val value = price(Items.ENCHANTED_BOOK, BOOK_PRICE) { wanted in it.storedEnchantments }
        return Trade(index, offer, Trade.Kind.BOOK, value, emeralds, owned)
    }

    private fun isNeeded(gear: ItemStack, player: Player): Boolean {
        if (player.inventory.countItem(gear.item) > 0) return false
        val worn = player.getItemBySlot(GearScore.armorSlot(gear) ?: return true)
        return worn.isEmpty || GearScore.armorScore(gear) > GearScore.armorScore(worn)
    }

    private fun price(item: Item, fallback: Double, matches: (ItemStack) -> Boolean = { true }): Double {
        val market = economy ?: return fallback
        return market.listings.filter { it.isBuyable && it.stack.`is`(item) && matches(it.stack) }
            .minOfOrNull { it.unitPrice }
            ?: Trading.directUnitPrice(market, item).takeIf { it > 0.0 }
            ?: fallback
    }

    private companion object {
        private const val EMERALD_PRICE = 15.0
        private const val BOOK_PRICE = 3_500.0
        private const val GEAR_PRICE = 3_000.0
        private const val MAX_COPIES = 4
        private const val EMERALD_RESERVE = 32

        private val TARGET_ENCHANTMENTS =
            listOf("mending", "protection", "unbreaking", "looting", "sharpness").map(Enchantment::of).toSet()

        private val FARM_GOODS = setOf(
            Items.STICK, Items.PAPER, Items.PUMPKIN, Item.of("melon"), Items.WHEAT, Items.CARROT, Items.POTATO,
            Items.COAL, Items.IRON_INGOT, Items.DRIED_KELP_BLOCK,
        )

        private val DIAMOND_GEAR = setOf(
            Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS,
            Items.DIAMOND_SWORD, Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE,
        )
    }
}

/**
 * The [offer] at [index] of a merchant, with what it is worth and how many of its books the bot already owns.
 *
 * @agent claude-opus-5-6
 */
private class Trade(
    val index: Int,
    val offer: MerchantOffer,
    val kind: Kind,
    val value: Double,
    val emeralds: Int = 0,
    val owned: Int = 0,
) {
    enum class Kind { BOOK, GEAR, FARM_GOODS }
}

/**
 * Walks up to [villager] and opens its offers.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun Agent.openMerchant(villager: Entity, abort: BooleanSupplier): MerchantMenu? {
    fun distance() = body.player.position().distanceTo(villager.position())
    if (distance() > 2.8) goTo(villager.position(), 2.6)
    if (distance() > 4.2) return null
    standStill()
    if (body.containerMenu != null) body.closeContainer()
    body.look(ViewRotation.fromVector(villager.eyePosition.subtract(body.player.eyePosition)), LookPurpose.AIM)
    waitTicks(1)
    body.interact(villager, InteractionHand.MAIN_HAND)
    tickConditional(24) {
        takeMovement()
        abort.asBoolean || body.containerMenu is MerchantMenu
    }
    val menu = body.containerMenu as? MerchantMenu ?: return null
    tickConditional(10) { abort.asBoolean || menu.offers.isNotEmpty() }
    return menu
}

/**
 * Buys [trade] once, and lays the payment out itself when selecting the offer did not; whether it got the result.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun StationMenu<MerchantMenu>.execute(trade: Trade, inventory: Inventory): Boolean {
    val offer = trade.offer
    val before = inventory.countItem(offer.result.item)
    select(trade.index)
    if (!await(8) { !item(2).isEmpty }) {
        for ((slot, cost) in listOf(offer.costA, offer.costB).withIndex()) {
            if (!cost.isEmpty && item(slot).isEmpty) place(inventory.slotOf(ItemMatch.of(cost.item)), slot)
        }
        if (!await(8) { !item(2).isEmpty }) return false
    }
    takeOnce(2)
    clear(2)
    return inventory.countItem(offer.result.item) > before
}
