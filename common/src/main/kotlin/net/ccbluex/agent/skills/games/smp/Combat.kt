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

import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.rotationTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.picks
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.isRoom
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

private const val THREAT_RANGE = 16.0

/**
 * What a bot does about the danger it is in this tick.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal sealed interface CombatDecision {
    data object Clear : CombatDecision

    data object WaitOutTag : CombatDecision

    data class EscapeTrap(val trap: Trap) : CombatDecision

    data class Evade(val hazard: Hazard) : CombatDecision

    data class TakeBuff(val buff: Buff, val threat: Player?) : CombatDecision

    data class Fight(val target: Player) : CombatDecision

    /**
     * Hits the raised shield of [target] with the axe in [axeSlot], then goes on with the weapon in [weaponSlot].
     */
    data class BreakShield(val target: Player, val axeSlot: Int, val weaponSlot: Int) : CombatDecision

    data class Flee(
        val threat: Player,
        val reason: FleeReason,
        val usesPearl: Boolean,
        val usesElytra: Boolean,
    ) : CombatDecision
}

/**
 * @agent claude-opus-5-6
 */
internal enum class FleeReason {
    CRITICAL_HEARTS,
    CRITICAL_TOTEMS,
    UNDER_KITTED,
    CORNERED,
    OUTMATCHED,
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val Player.isShieldUp: Boolean
    get() = isBlocking || isUsingItem && useItem.`is`(Items.SHIELD)

/**
 * Weighs traps, hazards and opponents, and hits shields.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Combat(
    private val session: Session,
    private val traps: Traps,
    private val hazards: Hazards,
    private val flight: Flight,
) {
    private val agent = session.agent
    private val senses = session.senses
    private val options get() = session.options
    private val player get() = agent.body.player

    val areHeartsCritical: Boolean
        get() = options.mode == Mode.LIFESTEAL &&
            (senses.hearts ?: Int.MAX_VALUE) <= options.lifesteal.criticalHearts

    fun assess(attacker: Player? = null, isLowOnTotems: Boolean = false): CombatDecision {
        val threat = nearestThreat(attacker)
        val trap = traps.find(isThreatened = threat != null || senses.isCombatTagged)
        if (trap != null) return CombatDecision.EscapeTrap(trap)
        return threat?.let { avoidDeath(it, isLowOnTotems) }
            ?: hazards.find(threat)?.let(CombatDecision::Evade)
            ?: threat?.takeIf { isUnderKitted() }?.let { flee(it, FleeReason.UNDER_KITTED) }
            ?: chooseBuff(threat, isLowOnTotems)?.let { CombatDecision.TakeBuff(it, threat) }
            ?: threat?.let(::engage)
            ?: if (senses.isCombatTagged) CombatDecision.WaitOutTag else CombatDecision.Clear
    }

    private fun nearestThreat(attacker: Player?): Player? {
        val near = session.opponents.filter {
            it.distanceTo(player) <= if (it === attacker) THREAT_RANGE * 1.5 else THREAT_RANGE
        }
        return near.firstOrNull { it === attacker } ?: near.minByOrNull { it.distanceTo(player) }
    }

    private fun flee(threat: Player, reason: FleeReason) =
        CombatDecision.Flee(threat, reason, flight.canPearlFrom(threat), flight.canGlide())

    private fun isUnderKitted() = options.kit?.avoidPvpWhenUnderKitted == true && !session.isCombatReady()

    private fun avoidDeath(threat: Player, isLowOnTotems: Boolean): CombatDecision? {
        val reason = when {
            areHeartsCritical -> FleeReason.CRITICAL_HEARTS
            isLowOnTotems -> FleeReason.CRITICAL_TOTEMS
            else -> return null
        }
        val canEat = !flight.canPearlFrom(threat) && player.absorptionAmount <= 0f
        val apple = if (canEat) Buff.healing(player) else null
        return apple?.let { CombatDecision.TakeBuff(it, threat) } ?: flee(threat, reason)
    }

    private fun chooseBuff(threat: Player?, isLowOnTotems: Boolean): Buff? {
        val isPressed = isLowOnTotems ||
            player.health <= Buff.PRESSED_HEALTH && (threat != null || senses.isCombatTagged)
        val apple = if (isPressed) Buff.healing(player) else null
        return apple ?: threat?.let { Buff.fighting(player, it) }
    }

    private fun engage(threat: Player): CombatDecision {
        val inventory = player.inventory
        val isCornered = isCornered()
        val isOutmatched = GearScore.own(player).score < GearScore.of(threat).score * 0.85 ||
            player.health <= 8f && inventory.countItem(Items.TOTEM_OF_UNDYING) == 0 ||
            isCornered && player.health <= 12f
        if (isOutmatched) return flee(threat, if (isCornered) FleeReason.CORNERED else FleeReason.OUTMATCHED)
        val axe = if (threat.isShieldUp) bestWeapon { it.`is`(ItemTags.AXES) } else -1
        if (axe < 0) return CombatDecision.Fight(threat)
        return CombatDecision.BreakShield(threat, axe, bestWeapon { it.`is`(Items.MACE) || it.`is`(ItemTags.SWORDS) })
    }

    private fun bestWeapon(isAllowed: (ItemStack) -> Boolean): Int = player.inventory.bestSlot {
        when {
            !isAllowed(it) -> 0.0
            it.`is`(Items.MACE) -> GearScore.weaponScore(it) + 1.0
            else -> GearScore.weaponScore(it)
        }
    }

    private fun isCornered(): Boolean {
        val feet = player.blockPosition()
        return Direction.Plane.HORIZONTAL.count { !agent.body.level.isRoom(feet.relative(it)) } >= 3
    }

    /**
     * One tick of getting an axe into a raised shield; true on the hit.
     */
    fun breakShield(decision: CombatDecision.BreakShield): Boolean {
        agent.skills.fight?.disengage()
        val target = decision.target
        if (!strike(target, decision.axeSlot)) {
            agent.walkTo(target.position(), 2.0)
            return false
        }
        if (!target.isShieldUp && decision.weaponSlot >= 0) agent.body.hold(decision.weaponSlot)
        return true
    }

    /**
     * Hits [target] with the item in [slot] once the look the server has meets it in reach, with nothing between.
     *
     * @agent claude-opus-5-6
     */
    fun strike(target: Player, slot: Int): Boolean {
        val body = agent.body
        val chest = target.position().add(0.0, target.eyeHeight * 0.65, 0.0)
        body.hold(slot)
        body.look(player.eyePosition.rotationTo(chest), LookPurpose.STEER)
        if (!body.picks(target, body.maxAttackReach) || !agent.navigator.canHit(target)) return false
        body.attack(target)
        body.swing(InteractionHand.MAIN_HAND)
        return true
    }
}
