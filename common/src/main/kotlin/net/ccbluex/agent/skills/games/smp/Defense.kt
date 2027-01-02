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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.voidrescue.EdgeHold
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items

private const val COUNT_COOLDOWN_TICKS = 20
private const val ESCAPING_PORTAL = "EscapingPortal"

/**
 * Keeps the bot alive: falls into the void, traps around portals and fights, before any task runs.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Defense(private val session: Session) {
    private val agent = session.agent
    private val player get() = agent.body.player
    private val senses = session.senses

    /**
     * What the server said of the combat tag, counted down.
     */
    var combatTagTicks = 0
        private set
    var hearts: Int? = null
        private set
    var isTeleportCancelled = false
    var needsHome = false
    var isHarvestingEnd = false

    private val traps = Traps(session)
    private val hazards = Hazards(session)
    private val flight = Flight(session)
    val portals = PortalTraps(session, traps, hazards, flight)
    val combat = Combat(session, traps, hazards, flight)

    private var attacker: Player? = null
    private var attackedAt = 0L
    private var safeGround: Vec3? = null
    private var isOverVoid = false
    private var isAtTrappedPortal = false
    private var isTrapped = false
    private var hadTotem = false
    private var hasLostTotem = false
    private var hadSpareTotems = false
    private var brokenShield: CombatDecision.BreakShield? = null
    private var nextBuffCountAt = 0L
    private var nextFleeCountAt = 0L

    fun onEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.CombatTagUpdated -> combatTagTicks = event.remainingTicks.coerceAtLeast(0)
            is ServerEvent.HeartsUpdated -> hearts = event.hearts
            is ServerEvent.TeleportCancelled -> isTeleportCancelled = true
            is ServerEvent.CommandRejected -> session.record(Stat.COMMANDS_REJECTED)
            else -> Unit
        }
    }

    fun attackedBy(player: Player) {
        attacker = player
        attackedAt = session.ticks
    }

    /**
     * True when a rescue, an escape or a fight took the tick.
     */
    fun tick(): Boolean {
        if (combatTagTicks > 0) combatTagTicks--
        watchTotems()
        return tickVoid() || tickPortal() || tickCombat()
    }

    private fun watchTotems() {
        if (hadTotem && !holdsTotem()) {
            hasLostTotem = true
            session.equipTotem()
            if (countTotems() <= 1) needsHome = true
        }
        if (countTotems() >= 2) hadSpareTotems = true
        hadTotem = holdsTotem()
    }

    private fun holdsTotem() = player.offhandItem.`is`(Items.TOTEM_OF_UNDYING)

    private fun countTotems() = player.inventory.countItem(Items.TOTEM_OF_UNDYING)

    /** @agent claude-opus-5-6 */
    private fun tickVoid(): Boolean {
        val level = agent.body.level
        val isFalling = EdgeHold.isOverVoid(player, player.position())
        if (player.onGround()) {
            if (level.dimension() == Level.END && (isHarvestingEnd || isNearVoid())) {
                agent.safeWalk = true
            }
            if (!isFalling) landed()
            return false
        }
        if (!isFalling) return isOverVoid && safeGround?.let(flight::glideTo) ?: false
        if (!isOverVoid && !fallsIntoVoid()) return false
        session.dropJob()
        isOverVoid = true
        val recovery = flight.leaveVoid(safeGround)
        session.equipTotem()
        if (recovery == VoidRecovery.ELYTRA_ROCKET_CLIMB && player.isFallFlying) session.record(Stat.ELYTRA_ESCAPES)
        session.enterPhase("VoidRescue", recovery.name)
        return true
    }

    private fun isNearVoid(): Boolean {
        val feet = player.blockPosition()
        return cells(feet.offset(-1, 0, -1), feet.offset(1, 0, 1))
            .any { it != feet && EdgeHold.isOverVoid(player, Vec3.atBottomCenterOf(it)) }
    }

    private fun fallsIntoVoid(): Boolean = !player.isFallFlying && !player.abilities.flying &&
        EdgeHold.fallsIntoVoid(agent.body, Input.EMPTY, untilLanding = true)

    private fun landed() {
        safeGround = player.position()
        if (!isOverVoid) return
        isOverVoid = false
        session.record(Stat.VOID_RESCUES)
        agent.body.releaseHotbarSlot()
        session.swapChestTo(ChestMode.CHESTPLATE)
    }

    private fun tickPortal(): Boolean {
        val trap = portals.find()
        if (trap == null) {
            if (isAtTrappedPortal) {
                session.record(Stat.PORTAL_TRAPS_ESCAPED)
                session.record(Stat.TRAPS_ESCAPED)
            }
            isAtTrappedPortal = false
            return false
        }
        isAtTrappedPortal = true
        val escape = portals.plan(trap)
        if (escape == PortalEscape.Teleport) {
            if (session.phase != ESCAPING_PORTAL || !session.isBusy) session.start(ESCAPING_PORTAL, ::teleportAway)
            return true
        }
        session.dropJob()
        portals.escape(trap, escape)
        if (escape == PortalEscape.ProtectFromFire) countBuff()
        session.enterPhase(ESCAPING_PORTAL, trap.hazards.first().name)
        return true
    }

    private suspend fun teleportAway() {
        session.isHit = false
        if (!session.teleportAway()) waitTicks(10)
    }

    private fun countBuff() {
        if (session.ticks < nextBuffCountAt) return
        nextBuffCountAt = session.ticks + COUNT_COOLDOWN_TICKS
        session.record(Stat.BUFFS_USED)
    }

    private fun tickCombat(): Boolean {
        val recentAttacker = attacker.takeIf { session.ticks - attackedAt <= 100 }
        val decision = combat.assess(recentAttacker, (hasLostTotem || hadSpareTotems) && countTotems() <= 1)
        if (isTrapped && decision !is CombatDecision.EscapeTrap) {
            isTrapped = false
            session.record(Stat.TRAPS_ESCAPED)
        }
        if (decision == CombatDecision.Clear) {
            hasLostTotem = false
            agent.skills.fight?.disengage()
            return false
        }
        session.dropJob()
        act(decision)
        return true
    }

    private fun act(decision: CombatDecision) = when (decision) {
        CombatDecision.Clear -> Unit
        CombatDecision.WaitOutTag -> waitOutTag()
        is CombatDecision.EscapeTrap -> {
            isTrapped = true
            traps.escape(decision.trap)
            session.enterPhase("EscapingTrap", decision.trap.kind.name)
        }
        is CombatDecision.Evade -> evade(decision.hazard)
        is CombatDecision.TakeBuff -> takeBuff(decision)
        is CombatDecision.BreakShield -> breakShield(decision)
        is CombatDecision.Fight -> fight(decision.target)
        is CombatDecision.Flee -> flee(decision)
    }

    private fun evade(hazard: Hazard) {
        session.swapChestTo(ChestMode.CHESTPLATE)
        if (hazards.evade(hazard)) session.record(Stat.BLAST_COVERS_PLACED)
        session.record(Stat.HAZARDS_EVADED)
        session.enterPhase("Evading", hazard.kind.name)
    }

    private fun takeBuff(decision: CombatDecision.TakeBuff) {
        armUp()
        agent.skills.fight?.disengage()
        decision.threat?.let { flight.stepAwayFrom(it.position(), distance = 6.0) }
        if (agent.take(decision.buff)) countBuff()
        session.enterPhase("Buffing", decision.buff.name)
    }

    private fun breakShield(decision: CombatDecision.BreakShield) {
        armUp()
        if (combat.breakShield(decision)) {
            brokenShield = decision
            if (!decision.target.isShieldUp) session.record(Stat.SHIELDS_DISABLED)
        }
        session.enterPhase("BreakingShield", decision.target.scoreboardName)
    }

    private fun fight(target: Player) {
        armUp()
        val opening = brokenShield?.takeIf { it.target === target }
        if (opening != null) {
            if (!target.isShieldUp && opening.weaponSlot >= 0) combat.strike(target, opening.weaponSlot)
            brokenShield = null
        }
        agent.skills.fight?.engage(target)
        session.enterPhase("Fighting", target.scoreboardName)
    }

    private fun flee(decision: CombatDecision.Flee) {
        val isUnderKitted = decision.reason == FleeReason.UNDER_KITTED
        if (isUnderKitted || decision.usesElytra || decision.reason == FleeReason.CRITICAL_TOTEMS) needsHome = true
        session.team.callForHelp(decision.threat.scoreboardName)
        if (isUnderKitted && session.ticks >= nextFleeCountAt) {
            nextFleeCountAt = session.ticks + COUNT_COOLDOWN_TICKS
            session.record(Stat.UNDER_KITTED_FLEES)
        }
        val isBoosted = flight.flee(decision.threat, decision.usesPearl, decision.usesElytra)
        if (isBoosted && decision.usesElytra && player.isFallFlying) session.record(Stat.ELYTRA_ESCAPES)
        session.enterPhase("Retreating", decision.reason.name)
    }

    private fun waitOutTag() {
        agent.skills.fight?.disengage()
        session.equipTotem()
        val wantsHome = session.bases.home != null && (needsHome || combat.areHeartsCritical)
        if (wantsHome || senses.isInSpawn) session.record(Stat.COMMANDS_HELD_BACK)
        session.enterPhase("CombatTag", "${senses.combatTagTicks}t")
    }

    private fun armUp() {
        session.swapChestTo(ChestMode.CHESTPLATE)
        session.equipTotem()
    }
}
