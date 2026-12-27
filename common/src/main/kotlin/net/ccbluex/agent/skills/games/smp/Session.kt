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
import net.ccbluex.agent.skills.night.isShutIn
import net.ccbluex.agent.skills.night.shelter
import net.ccbluex.agent.skills.night.waitForMorning
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Stateful tick runner backing [Smp]: coordinates combat-tag survival, crystal/anchor/mace hazard defense, automatic
 * offhand totem restock, raid evacuation, warmups, hidden base setup, live menu scanning, economy trading and farming.
 *
 * @agent gemini-4-neon
 */
internal class Session(
    val agent: Agent,
    val senses: Senses,
    val options: Options,
    initialStash: StashState = StashState(),
) {

    private val scope = TickScope(agent.logger)
    private val dangers = Dangers()
    internal val marketCache = MarketCache()
    private var job: Job? = null
    private var attacker: Player? = null
    private var attackedAt = -1000L
    internal var ticks = 0L
        private set
    internal var teleportFailures = 0
    internal var graveTries = 0
    internal var graveRetryAt = 0L
    internal var tradeRetryAt = 0L
    internal var auctionRetryAt = 0L
    internal var dryRetryAt = 0L
    internal var landingPos: BlockPos? = null
    internal var hitSignal = false
    private var hadOffhandTotem = false
    private var everCarriedMultipleTotems = false
    private var totemPoppedInFight = false
    internal var pendingEmergencyHome = false
    internal var evacuating = false
    private var announced = "Waiting"

    var phase = "Waiting"
        private set
    var goal: String? = null
        private set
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
    private var totemsRestocked = 0
    internal var basesEvacuated = 0
    internal var menuScansCompleted = 0
    internal var menuPagesScanned = 0
    internal var auctionsListed = 0
    internal var kelpDried = 0
    var hazardsEvaded = 0
        private set

    fun metrics(): Metrics = Metrics(
        teleportsCompleted = teleportsCompleted,
        teleportsAborted = teleportsAborted,
        blockedCommandsPrevented = blockedCommandsPrevented,
        flipsExecuted = flipsExecuted,
        itemsSold = itemsSold,
        itemsBought = itemsBought,
        itemsStashed = itemsStashed,
    )

    fun survivalMetrics(): SurvivalMetrics = SurvivalMetrics(
        baseBuilt = baseBuilt,
        heartsWithdrawn = heartsWithdrawn,
        gravesRecovered = gravesRecovered,
        tpaTrapsDenied = tpaTrapsDenied,
        cropsHarvested = cropsHarvested,
        totemsRestocked = totemsRestocked,
        basesEvacuated = basesEvacuated,
    )

    fun marketMetrics(): MarketMetrics = MarketMetrics(
        menuScansCompleted = menuScansCompleted,
        menuPagesScanned = menuPagesScanned,
        auctionsListed = auctionsListed,
        kelpDried = kelpDried,
    )

    fun tick() {
        ticks++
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
        hitSignal || senses.isCombatTagged || !agent.body.player.isAlive || evacuating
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
        if (evacuating || stashState.home == null && senses.serverHome == null) return
        if (!baseBuilt && stashState.chest == null && !stashState.isSealed) return
        val compromise = Evacuation.detectCompromise(agent, senses, stashState, options) ?: return
        evacuating = true
        goal = compromise.reason.name
        dropJob()
    }

    private fun handleIncomingRequests() {
        val accepted = Teleports.handleTeleportRequest(senses, options.mode) ?: return
        if (!accepted) tpaTrapsDenied++
    }

    private fun tickPvpAndCombatTag(): Boolean {
        val recentAttacker = attacker.takeIf { ticks - attackedAt <= ATTACKER_MEMORY_TICKS }
        val criticalTotems = (totemPoppedInFight || everCarriedMultipleTotems) &&
            Combat.countTotems(agent.body.player) <= 1
        return when (val decision = Combat.assess(agent, senses, options, recentAttacker, criticalTotems)) {
            is CombatDecision.EvadeHazard -> {
                dropJob()
                Combat.evadeStep(agent, decision)
                hazardsEvaded++
                enterPhase("Evading")
                goal = decision.hazard.name
                true
            }
            is CombatDecision.Fight -> {
                dropJob()
                if (Combat.restockOffhandTotem(agent)) totemsRestocked++
                agent.skills.fight?.engage(decision.target)
                enterPhase("Fighting")
                goal = decision.target.scoreboardName
                true
            }
            is CombatDecision.Flee -> {
                dropJob()
                if (decision.reason == "critical totem reserve") pendingEmergencyHome = true
                if (Combat.restockOffhandTotem(agent)) totemsRestocked++
                Combat.fleeStep(agent, decision.threat, decision.usePearl)
                enterPhase("Retreating")
                goal = decision.reason
                true
            }
            is CombatDecision.HoldOutTag -> {
                dropJob()
                if (Combat.restockOffhandTotem(agent)) totemsRestocked++
                Combat.holdOutTag(agent)
                val home = senses.serverHome ?: stashState.home
                if (needsEmergencyHome(home) || senses.isInSpawn) blockedCommandsPrevented++
                enterPhase("CombatTag")
                goal = "${decision.remainingTicks}t"
                true
            }
            CombatDecision.Clear -> {
                totemPoppedInFight = false
                agent.skills.fight?.disengage()
                false
            }
        }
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
            shouldStashNow() -> launch("Stashing") { stashValuables() }
            needsMarketScan() -> launch("ScanningMarket") { scanLiveMarket() }
            canFlipNow() -> launch("Flipping") { executeBestFlip() }
            canDryKelpNow() -> launch("DryingKelp") { dryFarmedKelp() }
            hasAuctionableInventory() -> launch("ListingAuction") { listBestAuction() }
            hasSellableInventory() -> launch("Trading") { sellBestInventory() }
            wantsUpgradePurchase() -> launch("Shopping") { buyNextUpgrade() }
            hasRipeFarm() -> launch("Farming") { farmCrops() }
            agent.body.level.isDarkOutside && !agent.isShutIn() -> launch("Sheltering") {
                if (agent.shelter()) agent.waitForMorning()
            }
            else -> launch("Idle") { waitTicks(10) }
        }
    }

    private fun launch(nextPhase: String, block: suspend () -> Unit) {
        enterPhase(nextPhase)
        goal = nextPhase
        job = scope.launch { block() }
    }

    private fun needsEmergencyHome(home: BlockPos?): Boolean {
        if (home == null || senses.commands.teleport.home == null) return false
        if (home.closerToCenterThan(agent.body.player.position(), HOME_NEAR_DISTANCE)) {
            pendingEmergencyHome = false
            return false
        }
        if (pendingEmergencyHome) return true
        if (options.mode != Mode.LIFESTEAL) return false
        val hearts = senses.hearts ?: return false
        return hearts <= options.lifesteal.criticalHearts
    }

    private fun needsHeartWithdrawal(): Boolean {
        if (options.mode != Mode.LIFESTEAL) return false
        val hearts = senses.hearts ?: return false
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

    private fun shouldStashNow(): Boolean {
        val count = Stash.countStashable(agent, senses)
        if (count < options.stash.minStashItems) return false
        return senses.commands.utility.enderChest != null || stashState.chest != null
    }

    private fun canDryKelpNow(): Boolean {
        if (!options.farm.dryKelp || ticks < dryRetryAt) return false
        val economy = effectiveEconomy() ?: return false
        val kelp = agent.body.player.inventory.countItem(Items.KELP)
        return kelp >= options.farm.dryBatchSize && SmpFarm.shouldDryKelp(economy, kelp)
    }

    private fun hasRipeFarm(): Boolean {
        val center = senses.serverHome ?: stashState.home ?: agent.body.player.blockPosition()
        return SmpFarm.hasRipeCrops(agent.body.level, center, options.farm.range)
    }

    private fun dropJob() {
        job?.cancel()
        job = null
    }

    private fun enterPhase(next: String) {
        phase = next
        if (announced != next) {
            announced = next
            agent.listener.phase(next)
        }
    }

    private companion object {
        const val ATTACKER_MEMORY_TICKS = 100L
        const val HOME_NEAR_DISTANCE = 16.0
    }
}
