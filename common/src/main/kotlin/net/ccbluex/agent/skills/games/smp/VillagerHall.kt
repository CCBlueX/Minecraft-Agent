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
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.market.Economy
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

    private const val PAYMENT1_SLOT = 0
    private const val PAYMENT2_SLOT = 1
    private const val RESULT_SLOT = 2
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
        nowTicks: Long = 0L,
        restockTracker: VillagerRestockTracker? = null,
    ): Boolean {
        if (!options.enabled) return false
        val ready = findNearbyVillagers(level, center, options.range)
            .any { restockTracker == null || !restockTracker.isDepleted(it.id, nowTicks) }
        if (!ready) return false
        val inv = player.inventory
        return inv.countItem(Items.EMERALD) > 0 || FARM_TRADE_INPUTS.any { inv.countItem(it) > 0 }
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
    ): VillagerTradeChoice? = VillagerOfferScorer.selectBest(offers, player, economy, options)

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
        nowTicks: Long = 0L,
        restockTracker: VillagerRestockTracker? = null,
    ): VillagerHallResult {
        if (!options.enabled || abort.asBoolean || senses.isCombatTagged) return VillagerHallResult()
        restockTracker?.clearExpired(nowTicks)
        val villagers = findNearbyVillagers(agent.body.level, center, options.range)
        if (villagers.isEmpty()) return VillagerHallResult()
        var emeralds = 0
        var books = 0
        var gear = 0
        var totalTrades = 0
        var totalSavings = 0.0
        var skippedDepleted = 0
        for (villager in villagers) {
            if (totalTrades >= options.maxTradesPerPass || abort.asBoolean || senses.isCombatTagged) break
            if (restockTracker != null && restockTracker.isDepleted(villager.id, nowTicks)) {
                restockTracker.recordSkipped()
                skippedDepleted++
                continue
            }
            val menu = openMerchant(agent, villager, abort) ?: continue
            val remaining = options.maxTradesPerPass - totalTrades
            val pass = tradeInOpenMerchant(
                agent, menu, villager.id, economy, options, remaining, nowTicks, restockTracker, abort,
            )
            emeralds += pass.emeraldsEarned
            books += pass.booksBought
            gear += pass.gearBought
            totalTrades += pass.tradesExecuted
            totalSavings += pass.estimatedMarketSavings
        }
        return VillagerHallResult(emeralds, books, gear, totalTrades, totalSavings, skippedDepleted)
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
        val menu = agent.body.containerMenu as? MerchantMenu ?: return null
        tickConditional(10) { abort.asBoolean || menu.offers.isNotEmpty() }
        return menu
    }

    private suspend fun tradeInOpenMerchant(
        agent: Agent,
        menu: MerchantMenu,
        villagerId: Int,
        economy: Economy?,
        options: VillagerOptions,
        budget: Int,
        nowTicks: Long,
        restockTracker: VillagerRestockTracker?,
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
                        savings += (
                            choice.estimatedMarketValue -
                                choice.emeraldCost * VillagerOfferScorer.DEFAULT_EMERALD_UNIT_COST
                            ).coerceAtLeast(0.0)
                    }
                    VillagerTradeKind.EMERALD_TO_GEAR -> {
                        gear += gained
                        savings += (
                            choice.estimatedMarketValue -
                                choice.emeraldCost * VillagerOfferScorer.DEFAULT_EMERALD_UNIT_COST
                            ).coerceAtLeast(0.0)
                    }
                }
            }
            if (restockTracker != null && isVillagerExhausted(menu.offers, agent.body.player, economy, options)) {
                restockTracker.markDepleted(villagerId, nowTicks, options.restockBackoffTicks)
            }
        } finally {
            agent.clearCarried(menu)
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return VillagerHallResult(emeralds, books, gear, executed, savings)
    }

    private fun isVillagerExhausted(
        offers: List<MerchantOffer>,
        player: Player,
        economy: Economy?,
        options: VillagerOptions,
    ): Boolean = offers.isNotEmpty() &&
        offers.any { it.isOutOfStock } &&
        selectBestTrade(offers, player, economy, options) == null

    private suspend fun executeSingleTrade(
        agent: Agent,
        menu: MerchantMenu,
        offerIndex: Int,
        offer: MerchantOffer,
    ): Int {
        val inv = agent.body.player.inventory
        val before = inv.countItem(offer.result.item)
        agent.body.selectMerchantTrade(offerIndex)
        tickConditional(8) { menu.slots.getOrNull(RESULT_SLOT)?.item?.isEmpty == false }
        if (menu.slots.getOrNull(RESULT_SLOT)?.item?.isEmpty != false) {
            loadPaymentFallback(agent, menu, offer)
            tickConditional(8) { menu.slots.getOrNull(RESULT_SLOT)?.item?.isEmpty == false }
        }
        val resultSlot = menu.slots.getOrNull(RESULT_SLOT) ?: return 0
        if (resultSlot.item.isEmpty) return 0
        agent.body.clickContainer(RESULT_SLOT, 0, ContainerInput.QUICK_MOVE)
        waitTicks(3)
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
}
