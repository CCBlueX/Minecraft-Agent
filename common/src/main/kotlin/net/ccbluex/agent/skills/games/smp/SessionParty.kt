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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Items
import java.util.Locale

private const val SHARED_CHEST_RETRY_TICKS = 30L
private const val FARMER_EXPAND_COOLDOWN_TICKS = 200L
private const val FARMER_DEPOSIT_THRESHOLD = 8

/**
 * Co-op party role orchestration, shared-chest handoffs, TPA queue handling and watcher perimeter sweeps for
 * [Session].
 *
 * @agent gemini-4-neon
 */
internal fun Session.processPendingTpaOffers() {
    while (pendingTpaOffers.isNotEmpty()) {
        val next = pendingTpaOffers.removeFirst()
        val sosExpiry = upgrades.activeSosAllies[next.offer.sender.lowercase(Locale.ROOT)]
        val allowRescue = stasisOptions.enabled && sosExpiry != null && ticks <= sosExpiry
        val verdict = Party.handleTpaOffer(
            pending = next,
            nowTicks = ticks,
            agent = agent,
            senses = liveSenses(),
            mode = options.mode,
            options = partyOptions,
            allowRescue = allowRescue,
        )
        when (verdict) {
            TpaVerdict.ACCEPT -> tpaAccepted++
            TpaVerdict.EXPIRED -> tpaExpired++
            TpaVerdict.DENY_UNTRUSTED,
            TpaVerdict.DENY_COMBAT_TAGGED,
            TpaVerdict.DENY_UNBANKED_LOOT,
            TpaVerdict.DENY_MODE_DISALLOWS_HERE,
            -> tpaTrapsDenied++
        }
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.checkWatcherPerimeter() {
    if (partyOptions.role != Role.WATCHER) return
    val active = activeStash()
    val home = activeDimensionHome() ?: partyOptions.sharedChest ?: return
    val raider = Party.detectEarlyRaider(agent, liveSenses(), home, options, partyOptions) ?: return
    if (ticks - lastRaidCalloutTick >= partyOptions.raidCalloutCooldownTicks) {
        if (Party.emitRaidWarning(senses, raider, home)) {
            teamAlertsSent++
            lastRaidCalloutTick = ticks
        }
    }
    if (!evacuating && (baseBuilt || active.chest != null || partyOptions.sharedChest != null)) {
        evacuating = true
        goal = "RAID_ALERT"
        dropJob()
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.shouldDepositFarmerSurplus(): Boolean {
    if (partyOptions.role != Role.FARMER || ticks < sharedChestRetryAt) return false
    val chest = sharedTeamChest() ?: return false
    if (!agent.body.level.getBlockState(chest).`is`(Blocks.CHEST)) return false
    val reserve = if (canFarmerExpand()) options.farm.expandReserve.coerceAtLeast(0) else 0
    val surplus = carriedCommodityCounts()
        .filterKeys { it in Party.SHARED_TRADE_GOODS }
        .values
        .sumOf { (it - reserve).coerceAtLeast(0) }
    return surplus >= FARMER_DEPOSIT_THRESHOLD
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.depositFarmerSurplus() {
    val chest = sharedTeamChest() ?: return
    val reserve = if (canFarmerExpand()) options.farm.expandReserve.coerceAtLeast(0) else 0
    val moved = Party.depositFarmSurplus(agent, chest, reserve, abortCheck())
    if (moved > 0) {
        sharedDeposited += moved
        itemsStashed += moved
    } else {
        sharedChestRetryAt = ticks + SHARED_CHEST_RETRY_TICKS
    }
}

private fun Session.canFarmerExpand(): Boolean = ticks >= farmerExpandRetryAt && hasExpandableFarm()

/**
 * @agent gemini-4-neon
 */
internal fun Session.shouldPullTraderSurplus(): Boolean {
    if (partyOptions.role != Role.TRADER || ticks < sharedChestRetryAt) return false
    val chest = sharedTeamChest() ?: return false
    if (!agent.body.level.getBlockState(chest).`is`(Blocks.CHEST)) return false
    val freeSlots = freeInventorySlots()
    return freeSlots > 4 && !hasSellableInventory()
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.pullTraderSurplus() {
    val chest = sharedTeamChest() ?: return
    val pulled = Party.pullSharedSurplus(agent, chest, abortCheck())
    if (pulled > 0) {
        sharedPulled += pulled
    } else {
        sharedChestRetryAt = ticks + SHARED_CHEST_RETRY_TICKS
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.shouldStockTeamConsumables(): Boolean {
    if (partyOptions.role != Role.TRADER || ticks < consumableStockRetryAt) return false
    val chest = sharedTeamChest() ?: return false
    if (!agent.body.level.getBlockState(chest).`is`(Blocks.CHEST)) return false
    val inv = agent.body.player.inventory
    val targets = partyOptions.sharedConsumables
    val hasExtraTotem = targets.minTotems > 0 && inv.countItem(Items.TOTEM_OF_UNDYING) > 1
    val hasExtraPearls = targets.minEnderPearls > 0 && inv.countItem(Items.ENDER_PEARL) > 2
    val hasExtraFuel = targets.minFuel > 0 &&
        (inv.countItem(Items.COAL) + inv.countItem(Items.CHARCOAL) + inv.countItem(Items.COAL_BLOCK)) > 4
    return hasExtraTotem || hasExtraPearls || hasExtraFuel
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.stockTeamConsumables() {
    val chest = sharedTeamChest() ?: return
    val stocked = Party.stockSharedConsumables(agent, chest, partyOptions.sharedConsumables, abortCheck())
    if (stocked > 0) {
        consumablesStocked += stocked
    } else {
        sharedConsumablesSatisfied = true
        consumableStockRetryAt = ticks + SHARED_CHEST_RETRY_TICKS
    }
}

/**
 * Selects and launches the next role-specialized task for [Role.FARMER], [Role.TRADER] or [Role.WATCHER]; returns
 * false for [Role.GENERAL] so [Session] falls through to its standard all-rounder priority ladder.
 *
 * @agent gemini-4-neon
 */
internal fun Session.launchRoleSpecificTask(): Boolean = when (partyOptions.role) {
    Role.GENERAL -> false
    Role.FARMER -> launchFarmerTask()
    Role.TRADER -> launchTraderTask()
    Role.WATCHER -> launchWatcherTask()
}

private fun Session.launchFarmerTask(): Boolean {
    when {
        launchBestRankedFarmTask() -> Unit
        canFarmerExpand() -> launch("ExpandingFarm") {
            expandFarmCrops()
            farmerExpandRetryAt = ticks + FARMER_EXPAND_COOLDOWN_TICKS
        }
        shouldDepositFarmerSurplus() -> launch("DepositingSurplus") { depositFarmerSurplus() }
        sharedTeamChest() == null && needsShulkerLiquidation() ->
            launch("UnpackingShulker") { unpackCommodityShulkerForSale() }
        sharedTeamChest() == null && hasSellableInventory() -> launch("Trading") { sellBestInventory() }
        needsFarmOverflow() -> launch("StoringOverflow") { storeFarmOverflow() }
        else -> launch("Idle") { waitTicks(10) }
    }
    return true
}

private fun Session.launchTraderTask(): Boolean {
    when {
        shouldStockTeamConsumables() -> launch("StockingTeam") { stockTeamConsumables() }
        needsShulkerLiquidation() -> launch("UnpackingShulker") { unpackCommodityShulkerForSale() }
        shouldStashNow() -> launch("Stashing") { stashValuables() }
        needsMarketScan() -> launch("ScanningMarket") { scanLiveMarket() }
        needsAuctionMaintenance() -> launch("RepricingAuction") { maintainAuctionBook() }
        needsPostedOrderClaim() -> launch("ClaimingOrder") { claimAndProcessPostedOrder() }
        canChainArbitrageNow() -> launch("ChainArbitrage") { executeChainArbitrage() }
        canFlipNow() -> launch("Flipping") { executeBestFlip() }
        canSnipeNow() -> launch("SnipingAuction") { executeBestSnipe() }
        canDryKelpNow() -> launch("DryingKelp") { dryFarmedKelp() }
        hasAuctionableInventory() -> launch("ListingAuction") { listBestAuction() }
        hasSellableInventory() -> launch("Trading") { sellBestInventory() }
        shouldPullTraderSurplus() -> launch("PullingSurplus") { pullTraderSurplus() }
        needsOrderTripRestock() -> launch("RestockingOrder") { pullForPartialOrder() }
        canPostProfitOrder() -> launch("PostingOrder") { postProfitOrder() }
        wantsUpgradePurchase() -> launch("Shopping") { buyNextUpgrade() }
        else -> launch("Idle") { waitTicks(10) }
    }
    return true
}

private fun Session.launchWatcherTask(): Boolean {
    when {
        shouldStashNow() -> launch("Stashing") { stashValuables() }
        else -> launch("Patrolling") { patrolPerimeter() }
    }
    return true
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.patrolPerimeter() {
    val home = activeDimensionHome() ?: partyOptions.sharedChest
    if (home == null) {
        waitTicks(10)
        return
    }
    val waypoints = Party.patrolWaypoints(home, partyOptions.patrolRadius)
    val waypoint = waypoints[patrolIndex % waypoints.size]
    patrolIndex = (patrolIndex + 1) % waypoints.size
    agent.goTo(Vec3.atBottomCenterOf(waypoint), 1.5)
    waitTicks(10)
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.sharedTeamChest(): BlockPos? = partyOptions.sharedChest ?: activeStash().chest
