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

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.danger.Dangers
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.market.AuctionBook
import net.ccbluex.agent.skills.night.isShutIn
import net.ccbluex.agent.skills.night.shelter
import net.ccbluex.agent.skills.night.waitForMorning
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Stateful tick runner backing [Smp]: coordinates combat-tag survival, crystal/anchor/mace hazard defense, automatic
 * offhand totem restock, raid evacuation, warmups, hidden base setup, live menu scanning, economy trading, fair-value
 * sniping, auto-smelter servicing, kit renewal and farming.
 *
 * @agent gemini-4-neon
 */
internal class Session(
    val agent: Agent,
    val senses: Senses,
    val options: Options,
    initialStash: StashState = StashState(),
    config: SessionConfig = SessionConfig(),
) {

    val statusRules: StatusRules = config.statusRules
    val restock: RestockOptions = config.restock
    var partyOptions: PartyOptions = config.partyOptions
        internal set
    val kitRenewalOptions: KitRenewalOptions = config.kitRenewal

    private val scope = TickScope(agent.logger)
    private val dangers = Dangers()
    internal val marketCache = MarketCache(config.fairValue)
    internal val auctionBook = AuctionBook(
        maxAuctionSlots = options.economy.live.auction.maxSlots,
        defaultTtlTicks = options.economy.live.auction.listingTtlTicks,
        ownerName = agent.body.player.scoreboardName,
    )
    private var job: Job? = null
    internal var attacker: Player? = null
    internal var attackedAt = -1000L
    internal var ticks = 0L
        internal set
    internal var teleportFailures = 0
    internal var graveTries = 0
    internal var graveRetryAt = 0L
    internal var tradeRetryAt = 0L
    internal var auctionRetryAt = 0L
    internal var orderRestockRetryAt = 0L
    internal var orderPostRetryAt = 0L
    internal var sharedChestRetryAt = 0L
    internal var consumableStockRetryAt = 0L
    internal var farmerExpandRetryAt = 0L
    internal var smelterRetryAt = 0L
    internal var kitRenewalRetryAt = 0L
    internal var lastRaidCalloutTick = -1000L
    internal var lastUnderKittedFleeTick = -100L
    internal var patrolIndex = 0
    internal var sharedConsumablesSatisfied = false
    internal var dryRetryAt = 0L
    internal var overflowRetryAt = 0L
    internal var landingPos: BlockPos? = null
    internal var hitSignal = false
    internal var teleportCancelledSignal = false
    internal var liveCombatTagTicks = 0
    internal var liveHearts: Int? = null
    internal var lastScoreboardLines: List<String> = emptyList()
    internal var lastScoreboardSet: Set<String> = emptySet()
    internal var hadOffhandTotem = false
    internal var everCarriedMultipleTotems = false
    internal var totemPoppedInFight = false
    internal var wasInTrap = false
    internal var wasInPortalTrap = false
    internal var activePortalTrap: PortalTrap? = null
    internal var lastBuffCountTick = -100L
    internal var pendingEmergencyHome = false
    internal var evacuating = false
    internal var pendingShieldFollowUp: Player? = null
    internal var pendingFollowUpSlot = -1
    internal val pendingTpaOffers = ArrayDeque<PendingTpa>()
    internal val compromisedLocations = LinkedHashSet<BlockPos>()
    internal val snipedItems = LinkedHashSet<Item>()
    internal val dimensionStashes = LinkedHashMap<String, StashState>().apply {
        if (initialStash.home != null || initialStash.chest != null) put(initialStash.dimensionId, initialStash)
    }
    private var announced = "Waiting"

    var phase = "Waiting"
        private set
    var goal: String? = null
        internal set
    internal var stashState = initialStash

    internal var teleportsCompleted = 0
    internal var teleportsAborted = 0
    internal var blockedCommandsPrevented = 0
    internal var flipsExecuted = 0
    internal var itemsSold = 0
    internal var itemsBought = 0
    internal var itemsStashed = 0
    internal var baseBuilt = initialStash.home != null && (initialStash.isSealed || initialStash.chest != null)
    internal var heartsWithdrawn = 0
    internal var gravesRecovered = 0
    internal var tpaTrapsDenied = 0
    internal var cropsHarvested = 0
    internal var totemsRestocked = 0
    internal var basesEvacuated = 0
    internal var menuScansCompleted = 0
    internal var menuPagesScanned = 0
    internal var auctionsListed = 0
    internal var kelpDried = 0
    internal var restocksCompleted = 0
    internal var shulkersEvacuated = 0
    internal var cropsPlanted = 0
    internal var overflowStashed = 0
    internal var chainsExecuted = 0
    internal var eventsParsed = 0
    internal var trapsEscaped = 0
    internal var buffsUsed = 0
    internal var blastCoversPlaced = 0
    internal var shieldsDisabled = 0
    internal var elytraEscapes = 0
    internal var auctionsRepriced = 0
    internal var auctionsReclaimed = 0
    internal var ordersPosted = 0
    internal var tpaAccepted = 0
    internal var tpaExpired = 0
    internal var sharedDeposited = 0
    internal var sharedPulled = 0
    internal var consumablesStocked = 0
    internal var teamAlertsSent = 0
    internal var snipesExecuted = 0
    internal var snipeExpectedProfit = 0.0
    internal var smelterItemsCollected = 0
    internal var smeltersRefueled = 0
    internal var kitItemsRestoredFromStorage = 0
    internal var kitItemsBought = 0
    internal var underKittedFlees = 0
    internal var portalTrapsEscaped = 0
    internal var portalTeleportsExecuted = 0
    internal var dimensionResourcesGathered = 0
    internal var chainArbitragesExecuted = 0
    var hazardsEvaded = 0
        internal set

    internal val isEffectivelyCombatTagged: Boolean
        get() = senses.isCombatTagged || liveCombatTagTicks > 0

    internal val effectiveHearts: Int?
        get() = liveHearts ?: senses.hearts

    internal val hasActiveJob: Boolean
        get() = job?.isActive == true

    fun tick() {
        ticks++
        pollServerFeedback()
        if (senses.state != RoundState.PLAYING || senses.isSpectator) {
            enterPhase("Waiting")
            dropJob()
            return
        }
        val player = agent.body.player
        if (!player.isAlive || player.isDeadOrDying) {
            dropJob()
            agent.body.respawn()
            return
        }
        maintainTotemState()
        handleIncomingRequests()
        checkWatcherPerimeter()
        checkBaseCompromise()
        if (tickPvpAndCombatTag()) {
            scope.tick()
            return
        }
        val sheltered = agent.isShutIn()
        if (dangers.tick(agent, sheltered)) {
            if (!sheltered) dropJob()
            enterPhase("Dangers")
            scope.tick()
            return
        }
        if (job?.isActive != true) launchNextTask()
        scope.tick()
    }

    fun damaged(source: Entity?) {
        hitSignal = true
        if (source is Player) {
            attacker = source
            attackedAt = ticks
        }
    }

    fun stop() {
        dropJob()
        agent.skills.fight?.disengage()
        scope.cancel()
    }

    internal fun abortCheck(): BooleanSupplier = BooleanSupplier {
        hitSignal || isEffectivelyCombatTagged || !agent.body.player.isAlive || evacuating
    }

    private fun maintainTotemState() {
        val player = agent.body.player
        val offhandTotem = player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)
        if (hadOffhandTotem && !offhandTotem) {
            totemPoppedInFight = true
            if (Combat.restockOffhandTotem(agent)) totemsRestocked++
            if (Combat.countTotems(player) <= 1) pendingEmergencyHome = true
        }
        if (Combat.countTotems(player) >= 2) everCarriedMultipleTotems = true
        hadOffhandTotem = player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)
    }

    private fun checkBaseCompromise() {
        val currentStash = activeStash()
        if (evacuating || currentStash.home == null && senses.serverHome == null) return
        if (!baseBuilt && currentStash.chest == null && !currentStash.isSealed) return
        val compromise = Evacuation.detectCompromise(agent, liveSenses(), currentStash, options) ?: return
        evacuating = true
        goal = compromise.reason.name
        dropJob()
    }

    private fun handleIncomingRequests() {
        processPendingTpaOffers()
        val accepted = Teleports.handleTeleportRequest(liveSenses(), options.mode) ?: return
        if (accepted) tpaAccepted++ else tpaTrapsDenied++
    }

    private fun launchNextTask() {
        hitSignal = false
        val home = senses.serverHome ?: stashState.home
        when {
            evacuating -> launch("Evacuating") { evacuateBase() }
            needsEmergencyHome(home) -> launch("RetreatHome") { retreatHome() }
            needsHeartWithdrawal() -> launch("BankingHearts") { withdrawAndStashHeart() }
            shouldLeaveSpawn() -> launch("LeavingSpawn") { leaveSpawn() }
            shouldRecoverGrave() -> launch("RecoveringGrave") { recoverGrave() }
            needsHiddenBase(home) -> launch("BuildingBase") { buildHiddenBase() }
            needsKitRenewal() -> launch("RenewingKit") { renewCombatKit() }
            launchRoleSpecificTask() -> Unit
            else -> launchGeneralTask()
        }
    }

    private fun launchGeneralTask() {
        when {
            shouldStashNow() -> launch("Stashing") { stashValuables() }
            needsMarketScan() -> launch("ScanningMarket") { scanLiveMarket() }
            needsAuctionMaintenance() -> launch("RepricingAuction") { maintainAuctionBook() }
            canChainArbitrageNow() -> launch("ChainArbitrage") { executeChainArbitrage() }
            canFlipNow() -> launch("Flipping") { executeBestFlip() }
            canSnipeNow() -> launch("SnipingAuction") { executeBestSnipe() }
            needsOrderTripRestock() -> launch("RestockingOrder") { pullForPartialOrder() }
            canDryKelpNow() -> launch("DryingKelp") { dryFarmedKelp() }
            hasAuctionableInventory() -> launch("ListingAuction") { listBestAuction() }
            hasSellableInventory() -> launch("Trading") { sellBestInventory() }
            canPostProfitOrder() -> launch("PostingOrder") { postProfitOrder() }
            wantsUpgradePurchase() -> launch("Shopping") { buyNextUpgrade() }
            needsFarmOverflow() -> launch("StoringOverflow") { storeFarmOverflow() }
            hasRipeFarm() -> launch("Farming") { farmCrops() }
            hasExpandableFarm() -> launch("ExpandingFarm") { expandFarmCrops() }
            needsSmelterService() -> launch("ServicingSmelter") { serviceSmelterAndHoppers() }
            agent.body.level.isDarkOutside && !agent.isShutIn() -> launch("Sheltering") {
                if (agent.shelter()) agent.waitForMorning()
            }
            else -> launch("Idle") { waitTicks(10) }
        }
    }

    internal fun launch(nextPhase: String, block: suspend () -> Unit) {
        enterPhase(nextPhase)
        goal = nextPhase
        job = scope.launch { block() }
    }

    internal fun needsEmergencyHome(home: BlockPos?): Boolean {
        if (home == null || senses.commands.teleport.home == null) return false
        val sameDimension = stashState.dimensionId == currentDimension()
        if (sameDimension && home.closerToCenterThan(agent.body.player.position(), HOME_NEAR_DISTANCE)) {
            pendingEmergencyHome = false
            return false
        }
        if (pendingEmergencyHome) return true
        if (options.mode != Mode.LIFESTEAL) return false
        val hearts = effectiveHearts ?: return false
        return hearts <= options.lifesteal.criticalHearts
    }

    private fun needsHeartWithdrawal(): Boolean {
        if (options.mode != Mode.LIFESTEAL) return false
        val hearts = effectiveHearts ?: return false
        return hearts > options.lifesteal.safeHeartBuffer && senses.commands.utility.withdrawHeart != null
    }

    private fun shouldLeaveSpawn(): Boolean =
        senses.isInSpawn && teleportFailures < options.teleport.maxAttempts

    private fun shouldRecoverGrave(): Boolean {
        val grave = senses.activeGrave ?: return false
        return ticks >= graveRetryAt && Graves.skipReason(grave, senses.clockMillis, graveTries, options.grave) == null
    }

    private fun needsHiddenBase(home: BlockPos?): Boolean =
        home == null && !senses.isInSpawn && landingPos != null && !baseBuilt

    internal fun shouldStashNow(): Boolean {
        val count = Stash.countStashable(agent, senses, stashKeepCounts())
        if (count < options.stash.minStashItems) return false
        return senses.commands.utility.enderChest != null || activeStash().chest != null
    }

    internal fun canDryKelpNow(): Boolean {
        if (!options.farm.dryKelp || ticks < dryRetryAt) return false
        val economy = effectiveEconomy() ?: return false
        val kelp = agent.body.player.inventory.countItem(Items.KELP)
        return kelp >= options.farm.dryBatchSize && SmpFarm.shouldDryKelp(economy, kelp)
    }

    internal fun needsFarmOverflow(): Boolean {
        if (!options.farm.overflowToChest || ticks < overflowRetryAt) return false
        val inv = agent.body.player.inventory
        val freeSlots = (0 until Inventory.INVENTORY_SIZE).count { inv.getItem(it).isEmpty }
        if (freeSlots > 6) return false
        val center = activeHomeCenter()
        return SmpFarmExpansion.hasOverflowTarget(agent.body.level, center, options.farm.range, activeStash().chest)
    }

    internal fun hasRipeFarm(): Boolean =
        SmpFarm.hasRipeCrops(agent.body.level, activeHomeCenter(), options.farm.range)

    internal fun hasExpandableFarm(): Boolean {
        if (!options.farm.expandFarm) return false
        val center = activeHomeCenter()
        val inv = agent.body.player.inventory
        val reserve = options.farm.expandReserve.coerceAtLeast(0)
        return listOf(Items.SUGAR_CANE, Items.BAMBOO, Items.CACTUS).any { crop ->
            inv.countItem(crop) > reserve &&
                SmpFarm.findExpansionSpots(agent.body.level, center, options.farm.range, crop).isNotEmpty()
        }
    }

    internal fun dropJob() {
        job?.cancel()
        job = null
    }

    internal fun enterPhase(next: String) {
        phase = next
        if (announced != next) {
            announced = next
            agent.listener.phase(next)
        }
    }

    private companion object {
        const val HOME_NEAR_DISTANCE = 16.0
    }
}
