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

import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

private const val GRAVE_RETRY_TICKS = 600L
private const val DRY_RETRY_TICKS = 100L

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.evacuateBase() {
    val active = activeStash()
    val oldHome = active.home ?: senses.serverHome
    val oldChest = active.chest
    when (val outcome = Evacuation.evacuate(agent, liveSenses(), active, options, BooleanSupplier { hitSignal })) {
        is EvacuationOutcome.Relocated -> {
            oldHome?.let(compromisedLocations::add)
            oldChest?.let(compromisedLocations::add)
            recordStash(outcome.newStash)
            itemsStashed += outcome.itemsSaved
            shulkersEvacuated += outcome.shulkersSaved
            teleportsCompleted++
            baseBuilt = true
            basesEvacuated++
            evacuating = false
            if (checkpointOptions.saveOnEvacuation) checkpointNow()
        }
        is EvacuationOutcome.Deferred -> waitTicks(10)
        is EvacuationOutcome.Failed -> {
            evacuating = false
            waitTicks(20)
        }
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.retreatHome() {
    val outcome = runGuardedTeleport(senses.commands.teleport.home, emptyList())
    if (outcome is TeleportOutcome.Arrived) {
        pendingEmergencyHome = false
    } else {
        waitTicks(20)
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.withdrawAndStashHeart() {
    val cmd = senses.commands.utility.withdrawHeart ?: return
    if (senses.isCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    senses.sendCommand(cmd)
    heartsWithdrawn += options.lifesteal.withdrawAmount
    waitTicks(5)
    itemsStashed += Stash.stashValuables(agent, senses, activeStash().chest, options, abortCheck())
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.escapePortalTrap() {
    val homeCmd = senses.commands.teleport.home
    if (homeCmd != null) {
        val outcome = runGuardedTeleport(homeCmd, emptyList())
        if (outcome is TeleportOutcome.Arrived) {
            portalTeleportsExecuted++
            return
        }
    }
    val rtp = PortalSafety.dimensionRtpPlan(liveSenses(), currentDimension())
    if (rtp != null) {
        val outcome = runGuardedTeleport(rtp.command, rtp.menuSteps)
        if (outcome is TeleportOutcome.Arrived) {
            portalTeleportsExecuted++
            return
        }
    }
    waitTicks(10)
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.leaveSpawn() {
    val homeCmd = senses.commands.teleport.home
    if (senses.serverHome != null && homeCmd != null) {
        if (runGuardedTeleport(homeCmd, emptyList()) is TeleportOutcome.Arrived) return
    }
    val rtp = PortalSafety.dimensionRtpPlan(liveSenses(), currentDimension())
    val outcome = runGuardedTeleport(rtp?.command, rtp?.menuSteps.orEmpty())
    if (outcome is TeleportOutcome.Arrived) {
        teleportFailures = 0
        landingPos = agent.body.player.blockPosition()
    } else if (outcome !is TeleportOutcome.Blocked) {
        teleportFailures++
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.recoverGrave() {
    graveTries++
    graveRetryAt = ticks + GRAVE_RETRY_TICKS
    when (val outcome = Graves.recover(agent, senses, options, graveTries - 1, abortCheck())) {
        is GraveOutcome.Recovered -> {
            gravesRecovered++
            graveTries = 0
        }
        is GraveOutcome.Skipped -> graveTries = 0
        else -> Unit
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.buildHiddenBase() {
    val landing = landingPos ?: agent.body.player.blockPosition()
    val built = Stash.buildHiddenBase(agent, senses, landing, options, abortCheck())
    if (built != null) {
        recordStash(built)
        baseBuilt = true
    } else {
        waitTicks(20)
    }
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.shouldStashNow(): Boolean =
    Stash.countStashable(agent, senses, stashKeepCounts()) >= options.stash.minStashItems &&
        (senses.commands.utility.enderChest != null || activeStash().chest != null)

/**
 * @agent gemini-4-neon
 */
internal fun Session.canDryKelpNow(): Boolean {
    if (!options.farm.dryKelp || ticks < dryRetryAt) return false
    val economy = effectiveEconomy() ?: return false
    val kelp = agent.body.player.inventory.countItem(Items.KELP)
    return kelp >= options.farm.dryBatchSize && SmpFarm.shouldDryKelp(economy, kelp)
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.needsFarmOverflow(): Boolean {
    if (!options.farm.overflowToChest || ticks < overflowRetryAt || freeInventorySlots() > 6) return false
    val center = activeHomeCenter()
    return SmpFarmExpansion.hasOverflowTarget(agent.body.level, center, options.farm.range, activeStash().chest)
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.hasRipeFarm(): Boolean =
    SmpFarm.hasRipeCrops(agent.body.level, activeHomeCenter(), options.farm.range)

/**
 * @agent gemini-4-neon
 */
internal fun Session.hasExpandableFarm(): Boolean {
    if (!options.farm.expandFarm) return false
    val center = activeHomeCenter()
    val inv = agent.body.player.inventory
    val reserve = options.farm.expandReserve.coerceAtLeast(0)
    return listOf(Items.SUGAR_CANE, Items.BAMBOO, Items.CACTUS).any { crop ->
        inv.countItem(crop) > reserve &&
            SmpFarm.findExpansionSpots(agent.body.level, center, options.farm.range, crop).isNotEmpty()
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.stashValuables() {
    val active = activeStash()
    val moved = Stash.stashValuables(agent, senses, active.chest, options, stashKeepCounts(), abortCheck())
    itemsStashed += moved
    recordStash(active.copy(stashedItems = active.stashedItems + moved))
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.farmCrops() {
    val center = activeHomeCenter()
    cropsHarvested += SmpFarm.harvestAndReplant(agent, center, options.farm, activeStash().chest, abortCheck())
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.expandFarmCrops() {
    cropsPlanted += SmpFarm.expandCrops(agent, activeHomeCenter(), options.farm, abortCheck())
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.storeFarmOverflow() {
    val center = activeHomeCenter()
    val moved = SmpFarm.depositOverflow(agent, center, options.farm.range, activeStash().chest, abortCheck())
    if (moved > 0) {
        overflowStashed += moved
        itemsStashed += moved
    } else {
        overflowRetryAt = ticks + DRY_RETRY_TICKS
    }
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.dryFarmedKelp() {
    val dried = SmpFarm.dryKelp(agent, options.farm.dryBatchSize, abortCheck())
    if (dried > 0) kelpDried += dried else dryRetryAt = ticks + DRY_RETRY_TICKS
}

/**
 * @agent gemini-4-neon
 */
internal suspend fun Session.runGuardedTeleport(command: String?, menuSteps: List<MenuButton>): TeleportOutcome {
    teleportCancelledSignal = false
    val outcome = Teleports.teleport(
        agent = agent,
        senses = liveSenses(),
        command = command,
        menuSteps = menuSteps,
        options = options.teleport,
        hitOccurred = BooleanSupplier { hitSignal },
        cancelled = BooleanSupplier { teleportCancelledSignal },
    )
    teleportCancelledSignal = false
    when (outcome) {
        is TeleportOutcome.Arrived -> teleportsCompleted++
        is TeleportOutcome.Aborted -> teleportsAborted++
        is TeleportOutcome.Blocked -> if (outcome.reason == BlockReason.COMBAT_TAGGED) blockedCommandsPrevented++
        TeleportOutcome.TimedOut -> Unit
    }
    return outcome
}

/**
 * @agent gemini-4-neon
 */
internal fun Session.metrics(): Metrics = Metrics(
    teleportsCompleted = teleportsCompleted,
    teleportsAborted = teleportsAborted,
    blockedCommandsPrevented = blockedCommandsPrevented,
    flipsExecuted = flipsExecuted,
    itemsSold = itemsSold,
    itemsBought = itemsBought,
    itemsStashed = itemsStashed,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.survivalMetrics(): SurvivalMetrics = SurvivalMetrics(
    baseBuilt = baseBuilt,
    heartsWithdrawn = heartsWithdrawn,
    gravesRecovered = gravesRecovered,
    tpaTrapsDenied = tpaTrapsDenied,
    cropsHarvested = cropsHarvested,
    totemsRestocked = totemsRestocked,
    basesEvacuated = basesEvacuated,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.marketMetrics(): MarketMetrics = MarketMetrics(
    menuScansCompleted = menuScansCompleted,
    menuPagesScanned = menuPagesScanned,
    auctionsListed = auctionsListed,
    kelpDried = kelpDried,
    listingsInvalidated = marketCache.listingsInvalidated,
    multiplierShifts = marketCache.multiplierShifts,
    restocksCompleted = restocksCompleted,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.defenseMetrics(): DefenseMetrics = DefenseMetrics(
    hazardsEvaded = hazardsEvaded,
    trapsEscaped = trapsEscaped,
    buffsUsed = buffsUsed,
    shulkersEvacuated = shulkersEvacuated,
    blastCoversPlaced = blastCoversPlaced,
    shieldsDisabled = shieldsDisabled,
    elytraEscapes = elytraEscapes,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.growthMetrics(): GrowthMetrics = GrowthMetrics(
    cropsPlanted = cropsPlanted,
    overflowStashed = overflowStashed,
    chainsExecuted = chainsExecuted,
    eventsParsed = eventsParsed,
    spawnerMobsKilled = spawnerMobsKilled,
    bulkShulkerItemsPacked = bulkShulkerItemsPacked,
    bulkShulkersUnpacked = bulkShulkersUnpacked,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.auctionMetrics(): AuctionMetrics = AuctionMetrics(
    activeSlots = auctionBook.activeCount,
    realizedProfit = auctionBook.realizedProfit,
    salesCompleted = auctionBook.totalSales,
    auctionsRepriced = auctionsRepriced,
    auctionsReclaimed = auctionsReclaimed,
    ordersPosted = ordersPosted,
    partialOrdersActive = auctionBook.activeIncompleteOrders().size,
    ordersClaimed = auctionBook.totalOrdersClaimed,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.partyMetrics(): PartyMetrics = PartyMetrics(
    tpaAccepted = tpaAccepted,
    tpaDenied = tpaTrapsDenied,
    tpaExpired = tpaExpired,
    sharedDeposited = sharedDeposited,
    sharedPulled = sharedPulled,
    consumablesStocked = consumablesStocked,
    teamAlertsSent = teamAlertsSent,
    duplicateBidsPrevented = maxOf(duplicateBidsPrevented, marketLedger?.duplicateBidsPrevented ?: 0),
    stasisRescues = upgrades.stasisRescues,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.snipeMetrics(): SnipeMetrics = SnipeMetrics(
    snipesExecuted = snipesExecuted,
    expectedProfit = snipeExpectedProfit,
    baitListingsRejected = marketCache.fairValue.rejectedBaitCount,
    trackedItems = marketCache.fairValue.trackedItemCount,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.renewalMetrics(): RenewalMetrics = RenewalMetrics(
    smelterItemsCollected = smelterItemsCollected,
    smeltersRefueled = smeltersRefueled,
    kitRestoredFromStorage = kitItemsRestoredFromStorage,
    kitItemsBought = kitItemsBought,
    underKittedFlees = underKittedFlees,
    xpBottlesThrown = xpBottlesThrown,
    chestSwaps = chestSwaps,
    suppliesCrafted = suppliesCrafted,
    potionsBrewed = potionsBrewed,
    kitShulkersUnpacked = kitShulkersUnpacked,
    villagerTrades = upgrades.villagerTrades,
    booksAcquired = upgrades.booksAcquired,
    anvilUpgrades = upgrades.anvilUpgrades,
    bottlesFilled = upgrades.bottlesFilled,
    smithingUpgrades = upgrades.smithingUpgrades,
    tableEnchants = upgrades.tableEnchants,
    booksMerged = upgrades.booksMerged,
    kitShulkersPacked = upgrades.kitShulkersPacked,
    depletedVillagersSkipped = upgrades.villagerRestock.skippedCount,
    grindstoneDisenchants = upgrades.grindstoneDisenchants,
    netheriteIngotsCrafted = upgrades.netheriteIngotsCrafted,
    templatesDuplicated = upgrades.templatesDuplicated,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.dimensionMetrics(): DimensionMetrics = DimensionMetrics(
    portalTrapsEscaped = portalTrapsEscaped,
    portalTeleportsExecuted = portalTeleportsExecuted,
    dimensionResourcesGathered = dimensionResourcesGathered,
    chainArbitragesExecuted = chainArbitragesExecuted,
    prePortalStashes = prePortalStashes,
    voidRescuesCompleted = voidRescuesCompleted,
)
