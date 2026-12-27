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
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.danger.Dangers
import net.ccbluex.agent.skills.farm.Crops
import net.ccbluex.agent.skills.farm.Farm
import net.ccbluex.agent.skills.farm.farm
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.night.isShutIn
import net.ccbluex.agent.skills.night.shelter
import net.ccbluex.agent.skills.night.waitForMorning
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import java.util.function.BooleanSupplier

/**
 * Stateful tick runner backing [Smp]: coordinates combat-tag survival, environmental dangers, warmups, hidden base
 * setup, heart preservation, grave recovery, economy trading and farming on one [TickScope].
 *
 * @agent gemini-4-neon
 */
internal class Session(
    val agent: Agent,
    val senses: Senses,
    val options: Options,
) {

    private val scope = TickScope(agent.logger)
    private val dangers = Dangers()
    private var job: Job? = null
    private var attacker: Player? = null
    private var attackedAt = -1000L
    internal var ticks = 0L
        private set
    private var teleportFailures = 0
    private var graveTries = 0
    private var graveRetryAt = 0L
    internal var tradeRetryAt = 0L
    private var landingPos: BlockPos? = null
    private var hitSignal = false
    private var announced = "Waiting"

    var phase = "Waiting"
        private set
    var goal: String? = null
        private set
    var stashState = StashState()
        private set

    private var teleportsCompleted = 0
    private var teleportsAborted = 0
    internal var blockedCommandsPrevented = 0
    internal var flipsExecuted = 0
    internal var itemsSold = 0
    internal var itemsBought = 0
    private var itemsStashed = 0
    private var baseBuilt = false
    private var heartsWithdrawn = 0
    private var gravesRecovered = 0
    private var tpaTrapsDenied = 0
    private var cropsHarvested = 0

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
        handleIncomingRequests()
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
        hitSignal || senses.isCombatTagged || !agent.body.player.isAlive
    }

    private fun handleIncomingRequests() {
        val accepted = Teleports.handleTeleportRequest(senses, options.mode) ?: return
        if (!accepted) tpaTrapsDenied++
    }

    private fun tickPvpAndCombatTag(): Boolean {
        val recentAttacker = attacker.takeIf { ticks - attackedAt <= ATTACKER_MEMORY_TICKS }
        return when (val decision = Combat.assess(agent, senses, options, recentAttacker)) {
            is CombatDecision.Fight -> {
                dropJob()
                Combat.ensureOffhandTotem(agent)
                agent.skills.fight?.engage(decision.target)
                enterPhase("Fighting")
                goal = decision.target.scoreboardName
                true
            }
            is CombatDecision.Flee -> {
                dropJob()
                Combat.fleeStep(agent, decision.threat, decision.usePearl)
                enterPhase("Retreating")
                goal = decision.reason
                true
            }
            is CombatDecision.HoldOutTag -> {
                dropJob()
                Combat.holdOutTag(agent)
                if (needsCriticalHeartRetreat(senses.serverHome ?: stashState.home) || senses.isInSpawn) {
                    blockedCommandsPrevented++
                }
                enterPhase("CombatTag")
                goal = "${decision.remainingTicks}t"
                true
            }
            CombatDecision.Clear -> {
                agent.skills.fight?.disengage()
                false
            }
        }
    }

    private fun launchNextTask() {
        hitSignal = false
        val home = senses.serverHome ?: stashState.home
        when {
            needsCriticalHeartRetreat(home) -> launch("RetreatHome") { retreatHome() }
            needsHeartWithdrawal() -> launch("BankingHearts") { withdrawAndStashHeart() }
            shouldLeaveSpawn() -> launch("LeavingSpawn") { leaveSpawn() }
            shouldRecoverGrave() -> launch("RecoveringGrave") { recoverGrave() }
            needsHiddenBase(home) -> launch("BuildingBase") { buildHiddenBase() }
            shouldStashNow() -> launch("Stashing") { stashValuables() }
            canFlipNow() -> launch("Flipping") { executeBestFlip() }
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

    private fun needsCriticalHeartRetreat(home: BlockPos?): Boolean {
        if (options.mode != Mode.LIFESTEAL) return false
        val hearts = senses.hearts ?: return false
        if (hearts > options.lifesteal.criticalHearts || home == null) return false
        if (senses.commands.teleport.home == null) return false
        return !home.closerToCenterThan(agent.body.player.position(), HOME_NEAR_DISTANCE)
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

    private fun hasRipeFarm(): Boolean {
        val center = senses.serverHome ?: stashState.home ?: agent.body.player.blockPosition()
        val level = agent.body.level
        val area = AABB(center).inflate(FARM_RANGE, 4.0, FARM_RANGE)
        val min = BlockPos.containing(area.minX, area.minY, area.minZ)
        val max = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
        return BlockPos.betweenClosed(min, max).any { pos ->
            val state = level.getBlockState(pos)
            !state.isAir && Crops.isRipe(level, pos, state)
        }
    }

    private suspend fun retreatHome() {
        val outcome = runGuardedTeleport(senses.commands.teleport.home, emptyList())
        if (outcome !is TeleportOutcome.Arrived) waitTicks(20)
    }

    private suspend fun withdrawAndStashHeart() {
        val cmd = senses.commands.utility.withdrawHeart ?: return
        if (senses.isCombatTagged) {
            blockedCommandsPrevented++
            return
        }
        senses.sendCommand(cmd)
        heartsWithdrawn += options.lifesteal.withdrawAmount
        waitTicks(5)
        itemsStashed += Stash.stashValuables(agent, senses, stashState.chest, options, abortCheck())
    }

    private suspend fun leaveSpawn() {
        val homeCmd = senses.commands.teleport.home
        if (senses.serverHome != null && homeCmd != null) {
            if (runGuardedTeleport(homeCmd, emptyList()) is TeleportOutcome.Arrived) return
        }
        val tp = senses.commands.teleport
        val outcome = runGuardedTeleport(tp.randomTeleport, tp.randomTeleportMenu)
        if (outcome is TeleportOutcome.Arrived) {
            teleportFailures = 0
            landingPos = agent.body.player.blockPosition()
        } else if (outcome !is TeleportOutcome.Blocked) {
            teleportFailures++
        }
    }

    private suspend fun recoverGrave() {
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

    private suspend fun buildHiddenBase() {
        val landing = landingPos ?: agent.body.player.blockPosition()
        val built = Stash.buildHiddenBase(agent, senses, landing, options, abortCheck())
        if (built != null) {
            stashState = built
            baseBuilt = true
        } else {
            waitTicks(20)
        }
    }

    private suspend fun stashValuables() {
        val moved = Stash.stashValuables(agent, senses, stashState.chest, options, abortCheck())
        itemsStashed += moved
        stashState = stashState.copy(stashedItems = stashState.stashedItems + moved)
    }

    private suspend fun farmCrops() {
        val center = senses.serverHome ?: stashState.home ?: agent.body.player.blockPosition()
        val farm = Farm(
            area = AABB(center).inflate(FARM_RANGE, 4.0, FARM_RANGE),
            chest = stashState.chest,
            delayTicks = 1..2,
        )
        cropsHarvested += agent.farm(farm)
    }

    private suspend fun runGuardedTeleport(command: String?, menuSteps: List<MenuButton>): TeleportOutcome {
        val outcome = Teleports.teleport(
            agent = agent,
            senses = senses,
            command = command,
            menuSteps = menuSteps,
            options = options.teleport,
            hitOccurred = BooleanSupplier { hitSignal },
        )
        when (outcome) {
            is TeleportOutcome.Arrived -> teleportsCompleted++
            is TeleportOutcome.Aborted -> teleportsAborted++
            is TeleportOutcome.Blocked -> if (outcome.reason == BlockReason.COMBAT_TAGGED) blockedCommandsPrevented++
            TeleportOutcome.TimedOut -> Unit
        }
        return outcome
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
        const val FARM_RANGE = 16.0
        const val GRAVE_RETRY_TICKS = 600L
    }
}
