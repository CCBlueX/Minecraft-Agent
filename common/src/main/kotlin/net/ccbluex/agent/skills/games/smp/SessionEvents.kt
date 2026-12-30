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

import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items
import java.util.Locale

/**
 * Live server-message polling, scoreboard diffing and [ServerEvent] feedback routing for [Session].
 *
 * @agent gemini-4-neon
 */
internal fun Session.pollServerFeedback() {
    if (liveCombatTagTicks > 0) liveCombatTagTicks--
    val drained = senses.drainServerLines()
    if (drained.isNotEmpty()) {
        for (event in StatusParser.parseAll(drained, statusRules)) {
            applyServerEvent(event)
        }
    }
    val board = senses.scoreboardLines
    if (board.isNotEmpty() && board != lastScoreboardLines) {
        val changed = board.filter { it !in lastScoreboardSet }
        lastScoreboardLines = board.toList()
        lastScoreboardSet = board.toHashSet()
        for (event in StatusParser.parseAll(changed, statusRules)) {
            applyServerEvent(event)
        }
    }
}

/**
 * Applies one live [event] to [Session] and [MarketCache], invalidating raced listings, updating multipliers,
 * syncing combat tags and hearts, aborting cancelled warmups and filtering live TPA requests.
 *
 * @agent gemini-4-neon
 */
internal fun Session.applyServerEvent(event: ServerEvent) {
    eventsParsed++
    marketCache.applyEvent(event, ticks)
    when (event) {
        is ServerEvent.CombatTagUpdated -> liveCombatTagTicks = event.remainingTicks.coerceAtLeast(0)
        is ServerEvent.TeleportCancelled -> teleportCancelledSignal = true
        is ServerEvent.HeartsUpdated -> liveHearts = event.hearts
        is ServerEvent.CommandRejected -> {
            val lower = event.reason.lowercase(Locale.ROOT)
            if ("combat" in lower) blockedCommandsPrevented++
        }
        is ServerEvent.TpaOffer -> handleLiveTpaOffer(event)
        is ServerEvent.SaleCompleted -> {
            val sold = auctionBook.recordSale(event.amount, event.channel, options.economy.live.auctionTaxRate)
            if (sold != null) marketCache.fairValue.recordFill(sold.item, ticks)
            checkpointOnSale()
        }
        is ServerEvent.PostedOrderFilled -> pendingPostedClaims++
        is ServerEvent.AuctionExpired -> auctionBook.markOldestExpired()
        is ServerEvent.TeamAlert -> handleTeamAlert(event)
        is ServerEvent.BalanceUpdated,
        is ServerEvent.SecondaryCurrencyUpdated,
        is ServerEvent.MultiplierUpdated,
        is ServerEvent.ListingUnavailable,
        -> Unit
    }
}

private fun Session.handleLiveTpaOffer(offer: ServerEvent.TpaOffer) {
    if (senses.pendingTeleportRequest != null) return
    pendingTpaOffers.addLast(PendingTpa(offer, ticks))
}

private const val SOS_RESCUE_TPA_WINDOW_TICKS = 600L

private fun Session.handleTeamAlert(alert: ServerEvent.TeamAlert) {
    val mate = if (stasisOptions.enabled) {
        StasisRescue.parseSosTeammate(alert.message, partyOptions.trustedTeammates)
    } else {
        null
    }
    if (mate != null) {
        upgrades.activeSosAllies[mate.lowercase(Locale.ROOT)] = ticks + SOS_RESCUE_TPA_WINDOW_TICKS
        if (partyOptions.role == Role.WATCHER) {
            val chamber = StasisRescue.chamberFor(mate, currentDimension(), stasisOptions)
            if (chamber != null) {
                if (upgrades.pendingStasisRescues.none { it.trapdoorPos == chamber.trapdoorPos }) {
                    upgrades.pendingStasisRescues.addLast(chamber)
                }
                goal = "STASIS_RESCUE"
                dropJob()
                return
            }
        }
    }
    triggerTeamEvacuation()
}

private fun Session.triggerTeamEvacuation() {
    if (evacuating) return
    val active = activeStash()
    val hasVault = active.home != null || activeDimensionHome() != null ||
        active.chest != null || partyOptions.sharedChest != null
    if (!hasVault) return
    evacuating = true
    goal = "TEAM_ALERT"
    dropJob()
}

/**
 * [Senses] view merging host state with live parsed [ServerEvent] combat-tag, heart and trusted-teammate overrides.
 *
 * @agent gemini-4-neon
 */
internal fun Session.liveSenses(): Senses = object : Senses by senses {
    override val combatTagTicks: Int
        get() = maxOf(senses.combatTagTicks, liveCombatTagTicks)

    override val isCombatTagged: Boolean
        get() = combatTagTicks > 0

    override val hearts: Int?
        get() = liveHearts ?: senses.hearts

    override fun isTeammate(entity: Entity): Boolean =
        senses.isTeammate(entity) ||
            (entity is Player && partyOptions.trustedTeammates.any { it.equals(entity.scoreboardName, true) })

    override fun isOpponent(entity: Entity): Boolean = !isTeammate(entity) && senses.isOpponent(entity)
}

private const val ATTACKER_MEMORY_TICKS = 100L
private const val BUFF_COUNT_COOLDOWN = 20L

/**
 * Evaluates PvP traps, burst hazards, combat buffs, fights, flees and combat tags on each [Session] tick.
 *
 * @agent gemini-4-neon
 */
internal fun Session.tickPvpAndCombatTag(): Boolean {
    val live = liveSenses()
    if (handleVoidRecoveryTick(live)) return true
    if (handlePortalSafetyTick(live)) return true
    val recentAttacker = attacker.takeIf { ticks - attackedAt <= ATTACKER_MEMORY_TICKS }
    val criticalTotems = (totemPoppedInFight || everCarriedMultipleTotems) &&
        Combat.countTotems(agent.body.player) <= 1
    val ownBase = activeStash().home
    val underKitted = kitRenewalOptions.enabled && kitRenewalOptions.avoidPvpWhenUnderKitted &&
        !KitRenewal.assess(agent.body.player, kitRenewalOptions).isCombatReady
    val decision = Combat.assess(agent, live, options, recentAttacker, criticalTotems, ownBase, underKitted)
    if (wasInTrap && decision !is CombatDecision.EscapeTrap) {
        trapsEscaped++
        wasInTrap = false
    }
    return applyCombatDecision(decision, live)
}

private fun Session.handleVoidRecoveryTick(live: Senses): Boolean {
    val wasWearingElytra = agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)
    val action = PortalSafety.voidRecoveryStep(agent, live, lastSafeGround)
    val nowWearingElytra = agent.body.player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)
    if (wasWearingElytra != nowWearingElytra) chestSwaps++
    if (action == VoidRecoveryAction.NONE || action == VoidRecoveryAction.EDGE_HOLD) {
        val player = agent.body.player
        val safe = player.onGround() && !PortalSafety.isOverVoid(agent.body.level, player.blockPosition())
        if (wasInVoidRecovery && safe) {
            voidRescuesCompleted++
            wasInVoidRecovery = false
            agent.body.releaseHotbarSlot()
            if (ArmorMaintenance.swapChestTo(agent, ChestMode.CHESTPLATE)) chestSwaps++
        }
        return false
    }
    dropJob()
    wasInVoidRecovery = true
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    if (action == VoidRecoveryAction.ELYTRA_ROCKET_CLIMB && agent.body.player.isFallFlying) elytraEscapes++
    enterPhase("VoidRescue")
    goal = action.name
    return true
}

private fun Session.handlePortalSafetyTick(live: Senses): Boolean {
    val portalTrap = PortalSafety.detectPortalTrap(agent, live)
    if (portalTrap == null) {
        if (wasInPortalTrap) {
            portalTrapsEscaped++
            trapsEscaped++
            wasInPortalTrap = false
            activePortalTrap = null
        }
        return false
    }
    wasInPortalTrap = true
    activePortalTrap = portalTrap
    val planned = PortalSafety.planStep(agent, live, portalTrap)
    if (planned == PortalEscapeAction.EMERGENCY_TELEPORT && !isEffectivelyCombatTagged) {
        if (phase != "EscapingPortal" || !hasActiveJob) {
            dropJob()
            launch("EscapingPortal") { escapePortalTrap() }
        }
        return true
    }
    dropJob()
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    val executed = PortalSafety.escapeStep(agent, live, portalTrap)
    if (executed == PortalEscapeAction.PRE_BUFF_FIRE_RESISTANCE && ticks - lastBuffCountTick >= BUFF_COUNT_COOLDOWN) {
        buffsUsed++
        lastBuffCountTick = ticks
    }
    if (isEffectivelyCombatTagged && portalTrap.shouldEmergencyTeleport) blockedCommandsPrevented++
    enterPhase("EscapingPortal")
    goal = portalTrap.hazards.firstOrNull()?.name ?: "PORTAL"
    return true
}

private fun Session.applyCombatDecision(decision: CombatDecision, live: Senses): Boolean {
    if (decision === CombatDecision.Clear) {
        totemPoppedInFight = false
        agent.skills.fight?.disengage()
        return false
    }
    dropJob()
    when (decision) {
        is CombatDecision.EscapeTrap -> handleTrapDecision(decision, live)
        is CombatDecision.EvadeHazard -> handleEvadeDecision(decision)
        is CombatDecision.ApplyBuff -> handleBuffDecision(decision)
        is CombatDecision.BreakShield -> handleBreakShieldDecision(decision)
        is CombatDecision.Fight -> handleFightDecision(decision)
        is CombatDecision.Flee -> handleFleeDecision(decision)
        is CombatDecision.HoldOutTag -> handleTagDecision(decision)
        CombatDecision.Clear -> Unit
    }
    return true
}

private fun Session.handleTrapDecision(decision: CombatDecision.EscapeTrap, live: Senses) {
    wasInTrap = true
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    TrapEscape.escapeStep(agent, live, decision.trap)
    enterPhase("EscapingTrap")
    goal = decision.trap.kind.name
}

private fun Session.handleEvadeDecision(decision: CombatDecision.EvadeHazard) {
    if (ArmorMaintenance.swapChestTo(agent, ChestMode.CHESTPLATE)) chestSwaps++
    if (Combat.evadeStep(agent, decision)) blastCoversPlaced++
    hazardsEvaded++
    enterPhase("Evading")
    goal = decision.hazard.name
}

private fun Session.handleBuffDecision(decision: CombatDecision.ApplyBuff) {
    if (ArmorMaintenance.swapChestTo(agent, ChestMode.CHESTPLATE)) chestSwaps++
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    if (Combat.buffStep(agent, decision) && ticks - lastBuffCountTick >= BUFF_COUNT_COOLDOWN) {
        buffsUsed++
        lastBuffCountTick = ticks
    }
    enterPhase("Buffing")
    goal = decision.buff.name
}

private fun Session.handleBreakShieldDecision(decision: CombatDecision.BreakShield) {
    if (ArmorMaintenance.swapChestTo(agent, ChestMode.CHESTPLATE)) chestSwaps++
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    val struck = Combat.breakShieldStep(agent, decision)
    if (struck) {
        pendingShieldFollowUp = decision.target
        pendingFollowUpSlot = decision.followUpSlot
        if (!CombatCounterplay.isShieldBlocking(decision.target)) shieldsDisabled++
    }
    enterPhase("BreakingShield")
    goal = decision.target.scoreboardName
}

private fun Session.handleFightDecision(decision: CombatDecision.Fight) {
    if (ArmorMaintenance.swapChestTo(agent, ChestMode.CHESTPLATE)) chestSwaps++
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    val followTarget = pendingShieldFollowUp
    if (followTarget === decision.target) {
        if (!CombatCounterplay.isShieldBlocking(decision.target) && pendingFollowUpSlot >= 0) {
            CombatCounterplay.followUpStrikeStep(agent, decision.target, pendingFollowUpSlot)
        }
        pendingShieldFollowUp = null
        pendingFollowUpSlot = -1
    }
    agent.skills.fight?.engage(decision.target)
    enterPhase("Fighting")
    goal = decision.target.scoreboardName
}

private fun Session.handleFleeDecision(decision: CombatDecision.Flee) {
    if (decision.reason == "critical totem reserve" || decision.useElytra || decision.reason == "under-kitted") {
        pendingEmergencyHome = true
    }
    maybeBroadcastSos(decision.threat.scoreboardName)
    if (decision.reason == "under-kitted" && ticks - lastUnderKittedFleeTick >= 20L) {
        underKittedFlees++
        lastUnderKittedFleeTick = ticks
    }
    if (decision.useElytra && ArmorMaintenance.swapChestTo(agent, ChestMode.ELYTRA)) chestSwaps++
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    val burst = Combat.fleeStep(agent, decision.threat, decision.usePearl, decision.useElytra)
    if (burst && decision.useElytra && agent.body.player.isFallFlying) elytraEscapes++
    enterPhase("Retreating")
    goal = decision.reason
}

private fun Session.handleTagDecision(decision: CombatDecision.HoldOutTag) {
    if (Combat.restockOffhandTotem(agent)) totemsRestocked++
    Combat.holdOutTag(agent)
    val home = activeDimensionHome()
    if (needsEmergencyHome(home) || senses.isInSpawn) blockedCommandsPrevented++
    enterPhase("CombatTag")
    goal = "${decision.remainingTicks}t"
}
