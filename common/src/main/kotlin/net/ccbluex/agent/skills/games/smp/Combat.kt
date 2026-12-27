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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items

/**
 * Combat and disengagement decision for an SMP tick.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface CombatDecision {

    /**
     * Engage [target] with the agent's combat ability.
     *
     * @agent gemini-4-neon
     */
    public data class Fight(public val target: Player) : CombatDecision

    /**
     * Disengage from [threat] for [reason], optionally throwing an escape pearl when [usePearl] is true.
     *
     * @agent gemini-4-neon
     */
    public data class Flee(
        public val threat: Player,
        public val usePearl: Boolean,
        public val reason: String,
    ) : CombatDecision

    /**
     * Remain alert without running blocked commands until the remaining [remainingTicks] of combat tag expire.
     *
     * @agent gemini-4-neon
     */
    public data class HoldOutTag(public val remainingTicks: Int) : CombatDecision

    /**
     * No PvP threat or active combat tag.
     *
     * @agent gemini-4-neon
     */
    public data object Clear : CombatDecision
}

/**
 * PvP threat assessment, combat-tag discipline, offhand totem management and pearl disengagement for SMP play.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object Combat {

    private const val THREAT_RANGE = 16.0
    private const val FLEE_STEP = 12.0
    private const val PEARL_TRIGGER_RANGE = 10.0
    private const val PEARL_AWAY_DISTANCE = 12.0
    private const val OUTMATCHED_RATIO = 0.85
    private const val LOW_HEALTH = 8f

    /**
     * Evaluates nearby enemy players, recent [attacker], gear advantage, totems, heart count and combat tag.
     */
    @JvmStatic
    public fun assess(
        agent: Agent,
        senses: Senses,
        options: Options,
        attacker: Player?,
    ): CombatDecision {
        val threat = nearestThreat(agent, senses, attacker)
        if (threat == null) {
            return if (senses.isCombatTagged) CombatDecision.HoldOutTag(senses.combatTagTicks) else CombatDecision.Clear
        }
        val player = agent.body.player
        val heartsCritical = options.mode == Mode.LIFESTEAL &&
            (senses.hearts ?: Int.MAX_VALUE) <= options.lifesteal.criticalHearts
        val own = GearScore.own(player)
        val enemy = GearScore.of(threat)
        val hasTotem = player.inventory.countItem(Items.TOTEM_OF_UNDYING) > 0
        val outmatched = own.score < enemy.score * OUTMATCHED_RATIO || (player.health <= LOW_HEALTH && !hasTotem)
        val distance = player.distanceTo(threat).toDouble()
        val canPearl = player.inventory.countItem(Items.ENDER_PEARL) > 0 &&
            !player.cooldowns.isOnCooldown(Items.ENDER_PEARL) &&
            distance <= PEARL_TRIGGER_RANGE
        return when {
            heartsCritical -> CombatDecision.Flee(threat, canPearl, "critical hearts")
            outmatched -> CombatDecision.Flee(threat, canPearl, "outmatched")
            else -> CombatDecision.Fight(threat)
        }
    }

    /**
     * Moves a totem of undying into the offhand when carried and not already equipped; returns whether the offhand
     * holds a totem afterwards.
     */
    @JvmStatic
    public fun ensureOffhandTotem(agent: Agent): Boolean {
        val inventory = agent.body.player.inventory
        if (inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)) return true
        val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            inventory.getItem(it).`is`(Items.TOTEM_OF_UNDYING)
        } ?: return false
        agent.body.swapWithOffhand(slot)
        return true
    }

    /**
     * Applies one tick of disengagement from [threat]: equips a totem if carried, throws an escape pearl when
     * [usePearl] is requested and a safe landing exists, and walks away from [threat].
     */
    @JvmStatic
    public fun fleeStep(agent: Agent, threat: Player, usePearl: Boolean): Boolean {
        agent.skills.fight?.disengage()
        ensureOffhandTotem(agent)
        val player = agent.body.player
        if (usePearl && tryEscapePearl(agent, threat)) return true
        val delta = player.position().subtract(threat.position()).multiply(1.0, 0.0, 1.0)
        val direction = if (delta.lengthSqr() >= 1.0E-4) delta.normalize() else Vec3(1.0, 0.0, 0.0)
        agent.walkTo(player.position().add(direction.scale(FLEE_STEP)), 1.0)
        return false
    }

    /**
     * Applies one tick of holding out an active combat tag with no immediate opponent in melee range.
     */
    @JvmStatic
    public fun holdOutTag(agent: Agent) {
        agent.skills.fight?.disengage()
        ensureOffhandTotem(agent)
    }

    private fun tryEscapePearl(agent: Agent, threat: Player): Boolean {
        val player = agent.body.player
        val slot = player.inventory.slotOf(ItemMatch.of(Items.ENDER_PEARL))
        if (slot < 0 || player.cooldowns.isOnCooldown(Items.ENDER_PEARL)) return false
        val rotation = Throws.pearlAway(
            world = agent.body.level,
            player = player,
            from = threat.position(),
            min = PEARL_AWAY_DISTANCE,
            entities = agent.body.players(),
        ) ?: return false
        agent.body.hold(slot)
        agent.body.look(rotation, LookPurpose.AIM)
        agent.body.useItem(InteractionHand.MAIN_HAND)
        agent.body.swing(InteractionHand.MAIN_HAND)
        agent.body.releaseHotbarSlot()
        return true
    }

    private fun nearestThreat(agent: Agent, senses: Senses, attacker: Player?): Player? {
        val player = agent.body.player
        if (attacker != null && isThreat(player, attacker, senses, THREAT_RANGE * 1.5)) return attacker
        return agent.body.players()
            .filter { other -> isThreat(player, other, senses, THREAT_RANGE) }
            .minByOrNull { it.distanceTo(player) }
    }

    private fun isThreat(self: Player, other: Player, senses: Senses, range: Double): Boolean =
        other !== self && other.isAlive && !other.isSpectator &&
            senses.isOpponent(other) && other.distanceTo(self) <= range
}
