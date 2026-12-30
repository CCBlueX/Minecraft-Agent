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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.market.FairValueOptions
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.PartyMarketLedger
import net.ccbluex.agent.skills.market.buyFromMenu
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

private const val SMELTER_RETRY_TICKS = 60L
private const val SNIPE_RETRY_TICKS = 20L

/**
 * Bundled optional profiles passed from [Smp] into [Session].
 *
 * @agent gemini-4-neon
 */
internal data class SessionConfig(
    val statusRules: StatusRules = StatusRules(),
    val restock: RestockOptions = RestockOptions(),
    val partyOptions: PartyOptions = PartyOptions(),
    val kitRenewal: KitRenewalOptions = KitRenewalOptions.DISABLED,
    val fairValue: FairValueOptions = FairValueOptions(),
    val snapshotStore: SmpSnapshotStore? = null,
    val checkpoint: SnapshotCheckpointOptions = SnapshotCheckpointOptions(),
    val marketLedger: PartyMarketLedger? = null,
    val brewOptions: BrewOptions = BrewOptions.DISABLED,
    val villagerOptions: VillagerOptions = VillagerOptions.DISABLED,
    val anvilOptions: AnvilOptions = AnvilOptions.DISABLED,
    val smithingOptions: SmithingOptions = SmithingOptions.DISABLED,
    val enchantingOptions: EnchantingOptions = EnchantingOptions.DISABLED,
    val grindstoneOptions: GrindstoneOptions = GrindstoneOptions.DISABLED,
    val netheriteCraftOptions: NetheriteCraftOptions = NetheriteCraftOptions.DISABLED,
    val stasisOptions: StasisOptions = StasisOptions.DISABLED,
)

/**
 * Current level dimension id for [Session].
 *
 * @agent gemini-4-neon
 */
internal fun Session.currentDimension(): String = agent.body.level.dimension()

/**
 * Returns the [StashState] belonging to the player's current dimension so coordinates never leak across dimensions.
 *
 * @agent gemini-4-neon
 */
internal fun Session.activeStash(): StashState {
    val dim = currentDimension()
    dimensionStashes[dim]?.let { return it }
    if (stashState.dimensionId == dim) return stashState
    return StashState(dimensionId = dim)
}

/**
 * Returns the saved [StashState] for [dimensionId], or null when none is recorded in that dimension.
 *
 * @agent gemini-4-neon
 */
internal fun Session.stashIn(dimensionId: String): StashState? =
    dimensionStashes[dimensionId]
        ?: stashState.takeIf { it.dimensionId == dimensionId && (it.home != null || it.chest != null) }

/**
 * Records [state] as the active stash for its [StashState.dimensionId].
 *
 * @agent gemini-4-neon
 */
internal fun Session.recordStash(state: StashState) {
    stashState = state
    if (state.home != null || state.chest != null) {
        dimensionStashes[state.dimensionId] = state
    }
}

/**
 * Saved home coordinate in the current dimension, avoiding cross-dimension fallback when in another dimension.
 *
 * @agent gemini-4-neon
 */
internal fun Session.activeDimensionHome(): BlockPos? {
    val active = activeStash()
    if (active.home != null) return active.home
    return senses.serverHome?.takeIf { stashState.dimensionId == currentDimension() }
}

/**
 * Home center in the current dimension, falling back to player position when the saved home is in another dimension.
 *
 * @agent gemini-4-neon
 */
internal fun Session.activeHomeCenter(): BlockPos =
    activeDimensionHome() ?: agent.body.player.blockPosition()

/**
 * Captures an immutable reconnect-resilient [SmpSnapshot] of [Session]: base/vault and compromised coordinates,
 * active `/ah` listings and partial buy-order progress, learned fair-value baselines, and party roster.
 *
 * @agent gemini-4-neon
 */
internal fun Session.snapshot(): SmpSnapshot {
    val currentDim = currentDimension()
    val currentStash = activeStash()
    if (stashState.home != null || stashState.chest != null) {
        dimensionStashes[stashState.dimensionId] = stashState
    }
    val primary = if (currentStash.home != null || currentStash.chest != null) currentStash else stashState
    return SmpSnapshot(
        stash = StashSnapshot(
            stash = primary,
            serverHome = senses.serverHome ?: primary.home,
            landingPos = landingPos,
            baseBuilt = baseBuilt,
            compromisedLocations = compromisedLocations.toSet(),
            dimensionId = currentDim,
            dimensionStashes = dimensionStashes.toMap(),
        ),
        auctions = auctionBook.snapshot(),
        market = marketCache.snapshot(),
        party = PartySnapshot(
            role = partyOptions.role,
            trustedTeammates = partyOptions.trustedTeammates.toSet(),
            sharedChest = partyOptions.sharedChest,
            pendingTpaOffers = pendingTpaOffers.toList(),
        ),
        savedAtTicks = ticks,
        farmYields = farmRanker.snapshot(),
        shulkerCatalog = upgrades.shulkerCatalog.snapshot(),
    )
}

/**
 * Restores [snapshot] into this [Session] after a disconnect or restart, preserving active `/ah` slots, partial
 * multi-trip order progress, dimension-separated vault and compromised coordinates, learned fair-value baselines
 * and party roster.
 *
 * @agent gemini-4-neon
 */
internal fun Session.restore(snapshot: SmpSnapshot) {
    ticks = maxOf(ticks, snapshot.savedAtTicks)
    dimensionStashes.clear()
    dimensionStashes.putAll(snapshot.stash.dimensionStashes)
    val primary = snapshot.stash.stash
    if (primary.home != null || primary.chest != null) {
        dimensionStashes[primary.dimensionId] = primary
    }
    val currentDim = currentDimension()
    stashState = dimensionStashes[currentDim] ?: primary
    landingPos = snapshot.stash.landingPos
    baseBuilt = snapshot.stash.baseBuilt ||
        (stashState.home != null && (stashState.isSealed || stashState.chest != null))
    compromisedLocations.clear()
    compromisedLocations.addAll(snapshot.stash.compromisedLocations)
    snapshot.stash.serverHome?.let { home ->
        if (senses.serverHome == null) senses.onHomeSet(home)
        if (stashState.home == null && stashState.dimensionId == primary.dimensionId) {
            recordStash(stashState.copy(home = home))
        }
    }
    auctionBook.restore(snapshot.auctions)
    marketCache.restore(snapshot.market)
    partyOptions = partyOptions.copy(
        role = snapshot.party.role,
        trustedTeammates = partyOptions.trustedTeammates + snapshot.party.trustedTeammates,
        sharedChest = snapshot.party.sharedChest ?: partyOptions.sharedChest,
    )
    pendingTpaOffers.clear()
    pendingTpaOffers.addAll(snapshot.party.pendingTpaOffers)
    if (snapshot.farmYields.isNotEmpty()) farmRanker.restore(snapshot.farmYields)
    if (snapshot.shulkerCatalog.isNotEmpty()) upgrades.shulkerCatalog.restore(snapshot.shulkerCatalog)
}

/**
 * Whether a fair-value-verified `/ah` snipe opportunity is currently actionable without violating slot or budget caps.
 *
 * @agent gemini-4-neon
 */
internal fun Session.canSnipeNow(): Boolean {
    if (ticks < tradeRetryAt || freeInventorySlots() <= 2) return false
    if (!auctionBook.hasFreeSlot && senses.commands.sellAuction(1L) != null) return false
    val economy = effectiveEconomy() ?: return false
    if (senses.commands.market.auction == null) return false
    val live = options.economy.live
    return marketCache.fairValue.bestSnipes(
        economy = economy,
        reserveBalance = options.economy.reserveBalance,
        taxRate = live.auctionTaxRate,
        undercutRatio = live.auctionUndercutRatio,
        minProfit = options.economy.minFlipProfit,
        ownerName = auctionBook.ownerName,
        nowTicks = ticks,
        exposure = live.exposure,
        committedByItem = effectiveCommittedByItem(),
    ).any { canAffordTeamExposure(it.listing.stack.item, it.listing.price, economy.balance) }
}

/**
 * Buys the highest-net-profit fair-value-verified `/ah` snipe listing and marks its item eligible for relisting.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.executeBestSnipe() {
    val economy = effectiveEconomy() ?: return
    val live = options.economy.live
    val snipe = marketCache.fairValue.bestSnipes(
        economy = economy,
        reserveBalance = options.economy.reserveBalance,
        taxRate = live.auctionTaxRate,
        undercutRatio = live.auctionUndercutRatio,
        minProfit = options.economy.minFlipProfit,
        ownerName = auctionBook.ownerName,
        nowTicks = ticks,
        exposure = live.exposure,
        committedByItem = effectiveCommittedByItem(),
    ).firstOrNull { canAffordTeamExposure(it.listing.stack.item, it.listing.price, economy.balance) } ?: return
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    if (buyListing(snipe.listing)) {
        marketCache.markListingBought(snipe.listing, ticks)
        snipedItems += snipe.listing.stack.item
        snipedCostByItem.merge(snipe.listing.stack.item, snipe.listing.price, Double::plus)
        syncMarketLedger()
        snipesExecuted++
        snipeExpectedProfit += snipe.expectedNetProfit
        itemsBought += snipe.listing.stack.count
    } else {
        marketCache.blacklistListing(snipe.listing.id, ticks)
        tradeRetryAt = ticks + SNIPE_RETRY_TICKS
    }
}

/**
 * Buys one [Listing] from `/shop` or `/ah`, matching auction listings by price and seller so spoof listings of the
 * same item are never clicked by mistake.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.buyListing(listing: Listing): Boolean {
    val market = senses.commands.market
    val command = if (listing.source == ListingSource.AUCTION) market.auction ?: market.shop else market.shop
    if (command == null) return false
    val ledger = marketLedger
    val claimed = listing.source == ListingSource.AUCTION && ledger != null
    val claimOk = !claimed ||
        ledger.tryClaimListing(listing.id, auctionBook.ownerName, ticks, listing.stack.item, listing.price)
    if (!claimOk) {
        duplicateBidsPrevented++
        return false
    }
    marketCache.recordAttemptedListing(listing)
    val countBefore = agent.body.player.inventory.countItem(listing.stack.item)
    val category = listing.category?.let { MenuButton.ByName(it) }
    val target = if (listing.source == ListingSource.AUCTION) {
        MenuButton.ByListing(
            item = ItemMatch.of(listing.stack.item),
            maxPrice = listing.price,
            seller = listing.seller,
            minCount = listing.stack.count,
        )
    } else {
        MenuButton.ByItem(ItemMatch.of(listing.stack.item))
    }
    val outcome = agent.buyFromMenu(
        openCommand = { senses.sendCommand(command) },
        category = category,
        target = target,
        spec = options.economy.shopMenu,
        abort = abortCheck(),
    )
    val bought = outcome is MenuOutcome.Succeeded &&
        agent.body.player.inventory.countItem(listing.stack.item) > countBefore
    if (claimed && !bought) ledger.releaseListing(listing.id, auctionBook.ownerName)
    return bought
}

/**
 * Whether a nearby hopper-fed collection chest or smelter/smoker is available for maintenance.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsSmelterService(): Boolean {
    if (ticks < smelterRetryAt || freeInventorySlots() <= 2) return false
    val center = activeHomeCenter()
    val includeSmelters = options.farm.dryKelp
    return SmpSmelter.hasServiceableStations(agent.body.level, center, options.farm.range, includeSmelters)
}

/**
 * Per-item counts kept out of `/ec` stashing: active combat-kit reserves (totems and obsidian) plus sniped `/ah`
 * items awaiting relisting.
 *
 * @agent gemini-4-neon
 */
internal fun Session.stashKeepCounts(): Map<Item, Int> {
    if (!kitRenewalOptions.enabled && snipedItems.isEmpty()) return emptyMap()
    val keep = LinkedHashMap<Item, Int>()
    if (kitRenewalOptions.enabled) {
        val t = kitRenewalOptions.thresholds
        if (t.minTotems > 0) keep[Items.TOTEM_OF_UNDYING] = t.minTotems
        if (t.minObsidian > 0) keep[Items.OBSIDIAN] = t.minObsidian
    }
    for (item in snipedItems) keep[item] = Int.MAX_VALUE
    return keep
}

/**
 * Collects finished stacks from hopper-fed collection chests and services nearby smokers/furnaces cleanly.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.serviceSmelterAndHoppers() {
    val center = activeHomeCenter()
    val result = SmpSmelter.serviceSmelters(
        agent = agent,
        center = center,
        range = options.farm.range,
        minFuelItems = 4,
        abort = abortCheck(),
    )
    smelterItemsCollected += result.itemsCollected
    if (result.fuelLoaded > 0) smeltersRefueled++
    if (result.itemsCollected > 0) kelpDried += result.itemsCollected
    smelterRetryAt = ticks + SMELTER_RETRY_TICKS
}

/**
 * Whether combat-kit renewal is enabled, off cooldown and reports missing or worn-down kit items.
 *
 * @agent gemini-4-neon
 */
internal fun Session.needsKitRenewal(): Boolean {
    if (!kitRenewalOptions.enabled || ticks < kitRenewalRetryAt || isEffectivelyCombatTagged) return false
    val player = agent.body.player
    if (!KitRenewal.assess(player, kitRenewalOptions).isCombatReady) return true
    if (!kitRenewalOptions.mendWithXpBottles) return false
    if (!ArmorMaintenance.needsMendingRepair(player, kitRenewalOptions.mendTriggerRatio)) return false
    val hasBottles = player.inventory.countItem(ArmorMaintenance.EXPERIENCE_BOTTLE) > 0
    val canBuy = effectiveEconomy()?.let {
        ArmorMaintenance.selectXpBottleListing(
            it,
            options.economy.reserveBalance,
            marketCache.fairValue,
            kitRenewalOptions.maxAuctionOverpayRatio,
        ) != null
    } == true
    return hasBottles || canBuy
}

/**
 * Restores combat readiness from `/ec`, vault chests and `/shop` or fair-value-checked `/ah` listings.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Session.renewCombatKit() {
    if (isEffectivelyCombatTagged) {
        blockedCommandsPrevented++
        return
    }
    val economy = effectiveEconomy()
    val renewalSenses = if (economy != null) {
        object : Senses by liveSenses() {
            override val economy = economy
        }
    } else {
        liveSenses()
    }
    val chests = listOfNotNull(activeStash().chest, partyOptions.sharedChest)
    val outcome = KitRenewal.renewKit(
        agent = agent,
        senses = renewalSenses,
        options = options,
        kitOptions = kitRenewalOptions,
        stashChests = chests,
        fairValue = marketCache.fairValue,
        abort = abortCheck(),
    )
    kitItemsRestoredFromStorage += outcome.fromStorage
    kitItemsBought += outcome.fromMarket
    itemsBought += outcome.fromMarket
    xpBottlesThrown += outcome.xpBottlesThrown
    suppliesCrafted += outcome.suppliesCrafted
    kitShulkersUnpacked += outcome.kitShulkersUnpacked
    if (outcome.fromMarket > 0) restocksCompleted++
    if (!outcome.readiness.isCombatReady) {
        kitRenewalRetryAt = ticks + kitRenewalOptions.retryCooldownTicks.coerceAtLeast(10)
    }
}
