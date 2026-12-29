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
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.burnTicks
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.craft.smelt
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.market.ArbitrageChoice
import net.ccbluex.agent.skills.market.ArbitrageOptions
import net.ccbluex.agent.skills.market.ChainArbitrage
import net.ccbluex.agent.skills.market.ChainArbitragePlan
import net.ccbluex.agent.skills.market.ChainPlan
import net.ccbluex.agent.skills.market.ConversionStep
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.ProcessingKind
import net.ccbluex.agent.skills.market.ProfitChains
import net.ccbluex.agent.skills.market.SaleChannel
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

private const val CHAIN_ARB_RETRY_TICKS = 20L

private val SMELT_FUELS: List<Item> = listOf(
    Items.COAL,
    Items.CHARCOAL,
    Items.DRIED_KELP_BLOCK,
    Items.BLAZE_ROD,
    Items.BAMBOO_BLOCK,
    Items.BAMBOO,
    Items.STICK,
)

/**
 * Multi-step crafting and smelting chain selection and cross-item spread arbitrage helpers for [Session].
 *
 * @agent gemini-4-neon
 */
internal fun Session.bestCarriedChain(economy: Economy): ChainPlan? {
    val counts = carriedCommodityCounts()
    val executableSteps = ProfitChains.catalogFor(economy).filter { canExecuteStep(it) }
    if (executableSteps.isEmpty()) return null
    return counts.entries
        .mapNotNull { (item, count) ->
            ProfitChains.bestChain(economy, item, count, steps = executableSteps)
                ?.takeIf { it.steps.isNotEmpty() }
        }
        .maxByOrNull { it.economics.expectedNetProfit }
}

/**
 * Whether a cross-item buy -> craft/smelt/smoke -> sell spread opportunity is executable right now and beats direct
 * same-item flips on net `$/min`.
 *
 * @agent gemini-4-neon
 */
internal fun Session.canChainArbitrageNow(): Boolean {
    if (ticks < tradeRetryAt || freeInventorySlots() <= 2) return false
    val economy = effectiveEconomy() ?: return false
    val market = senses.commands.market
    if (market.auction == null && market.shop == null) return false
    val plan = bestExecutableChainArbitrage(economy) ?: return false
    return hasExitChannelCommand(plan.economics.channel)
}

/**
 * Buys an underpriced raw listing, processes it through its [ChainArbitragePlan.steps], and liquidates the finished
 * product through `/orders`, `/sell`, or `/ah`.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.executeChainArbitrage() {
    val economy = effectiveEconomy() ?: return
    val plan = bestExecutableChainArbitrage(economy) ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    if (!buyListing(plan.listing)) {
        marketCache.blacklistListing(plan.listing.id, ticks)
        tradeRetryAt = ticks + CHAIN_ARB_RETRY_TICKS
        return
    }
    marketCache.markListingBought(plan.listing, ticks)
    itemsBought += plan.listing.stack.count
    for (step in plan.steps) {
        if (abortCheck().asBoolean) return
        val available = agent.body.player.inventory.countItem(step.conversion.input)
        val batches = available / step.conversion.inputCount.coerceAtLeast(1)
        if (batches <= 0) break
        if (executeConversionStep(step, batches) <= 0) break
    }
    val outputCount = agent.body.player.inventory.countItem(plan.output)
    if (outputCount <= 0) {
        tradeRetryAt = ticks + CHAIN_ARB_RETRY_TICKS
        return
    }
    val sold = liquidateChainOutput(plan, outputCount)
    if (sold > 0) {
        chainArbitragesExecuted++
        chainsExecuted++
        itemsSold += sold
        checkpointOnSale()
    } else {
        tradeRetryAt = ticks + CHAIN_ARB_RETRY_TICKS
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.executeChainSale(chain: ChainPlan): Int {
    for (step in chain.steps) {
        if (abortCheck().asBoolean) return 0
        val available = agent.body.player.inventory.countItem(step.conversion.input)
        val batches = available / step.conversion.inputCount.coerceAtLeast(1)
        if (batches <= 0) break
        val produced = executeConversionStep(step, batches)
        if (produced <= 0) break
    }
    val outputCount = agent.body.player.inventory.countItem(chain.output)
    if (outputCount <= 0) return 0
    val order = chain.order
    return if (chain.economics.channel == SaleChannel.BUY_ORDER && order != null) {
        deliverOrder(order, outputCount).also { marketCache.markOrderDelivered(order, it) }
    } else {
        directSell(chain.output, outputCount)
    }
}

private fun Session.bestExecutableChainArbitrage(economy: Economy): ChainArbitragePlan? {
    val executable = ProfitChains.catalogFor(economy).filter { canExecuteStep(it) }
    if (executable.isEmpty()) return null
    val live = options.economy.live
    val allowAh = senses.commands.sellAuction(1L) != null && auctionBook.hasFreeSlot
    val arbOptions = ArbitrageOptions(
        reserveBalance = options.economy.reserveBalance,
        minMargin = options.economy.minFlipMargin,
        minProfit = options.economy.minFlipProfit,
        auctionTaxRate = live.auctionTaxRate,
        auctionUndercutRatio = live.auctionUndercutRatio,
        allowAuctionExit = allowAh,
        exposure = live.exposure,
    )
    val choice = ChainArbitrage.bestOpportunity(
        economy = economy,
        options = arbOptions,
        steps = executable,
        fairValue = marketCache.fairValue,
        ownerName = auctionBook.ownerName,
        committedByItem = effectiveCommittedByItem(),
    )
    return (choice as? ArbitrageChoice.ChainSpread)
        ?.plan
        ?.takeIf { canAffordTeamExposure(it.listing.stack.item, it.listing.price, economy.balance) }
}

private suspend fun Session.liquidateChainOutput(plan: ChainArbitragePlan, outputCount: Int): Int =
    when (plan.economics.channel) {
        SaleChannel.BUY_ORDER -> {
            val order = plan.exitOrder
            if (order != null) {
                deliverOrder(order, outputCount).also { marketCache.markOrderDelivered(order, it) }
            } else {
                directSell(plan.output, outputCount)
            }
        }
        SaleChannel.AUCTION_HOUSE -> listArbitrageAuction(plan, outputCount)
        SaleChannel.DIRECT_SELL -> directSell(plan.output, outputCount)
    }

private suspend fun Session.listArbitrageAuction(plan: ChainArbitragePlan, outputCount: Int): Int {
    val price = plan.exitAuctionPrice ?: return directSell(plan.output, outputCount)
    val cmd = senses.commands.sellAuction(price) ?: return directSell(plan.output, outputCount)
    val slot = agent.body.player.inventory.slotOf(ItemMatch.of(plan.output))
    if (slot < 0) return 0
    val before = agent.body.player.inventory.getItem(slot).count
    agent.body.hold(slot)
    senses.sendCommand(cmd)
    waitTicks(2)
    agent.body.releaseHotbarSlot()
    val listed = (before - agent.body.player.inventory.getItem(slot).count).coerceAtLeast(0)
    if (listed > 0) {
        auctionBook.recordListed(plan.output, listed, price, ticks)
        auctionsListed++
        auctionRetryAt = ticks + options.economy.live.auctionCooldownTicks
    }
    return listed
}

private fun Session.hasExitChannelCommand(channel: SaleChannel): Boolean = when (channel) {
    SaleChannel.BUY_ORDER -> senses.commands.market.orders != null
    SaleChannel.DIRECT_SELL -> senses.commands.market.sell != null
    SaleChannel.AUCTION_HOUSE -> senses.commands.sellAuction(1L) != null && auctionBook.hasFreeSlot
}

internal suspend fun Session.executeConversionStep(step: ConversionStep, batches: Int): Int {
    val conv = step.conversion
    return when (step.kind) {
        ProcessingKind.SMOKE -> {
            val dried = SmpFarm.dryKelp(agent, batches * conv.inputCount, abortCheck())
            if (dried > 0) kelpDried += dried
            dried
        }
        ProcessingKind.SMELT -> agent.smelt(setOf(conv.input), batches * conv.inputCount, SMELT_FUELS)
        ProcessingKind.CRAFT -> {
            val recipe = GridRecipes.of(conv.output).firstOrNull() ?: return 0
            agent.craft(recipe, batches) * conv.outputCount
        }
    }
}

internal fun Session.canExecuteStep(step: ConversionStep): Boolean = when (step.kind) {
    ProcessingKind.CRAFT -> GridRecipes.of(step.conversion.output).isNotEmpty()
    ProcessingKind.SMOKE, ProcessingKind.SMELT -> hasCarryFuel() && hasNearbyStation(step.kind)
}

private fun Session.hasCarryFuel(): Boolean =
    SMELT_FUELS.any { burnTicks(it) > 0 && agent.body.player.inventory.countItem(it) > 0 }

private fun Session.hasNearbyStation(kind: ProcessingKind): Boolean {
    val inv = agent.body.player.inventory
    if (kind == ProcessingKind.SMOKE && inv.countItem(Items.SMOKER) > 0) return true
    if (inv.countItem(Items.FURNACE) > 0) return true
    val center = agent.body.player.blockPosition()
    val level = agent.body.level
    for (dy in -3..3) {
        for (dx in -12..12) {
            for (dz in -12..12) {
                val state = level.getBlockState(center.offset(dx, dy, dz))
                if (state.`is`(Blocks.SMOKER) || state.`is`(Blocks.FURNACE)) return true
            }
        }
    }
    return false
}
