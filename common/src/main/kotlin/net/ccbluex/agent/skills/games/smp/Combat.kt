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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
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
import kotlin.math.atan2

/**
 * High-burst modern PvP hazard requiring immediate positional evasion or shielding.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class HazardKind {
    END_CRYSTAL,
    RESPAWN_ANCHOR,
    MACE_DROP,
}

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
     * Evade an immediate burst threat ([hazard]) centered at [origin], optionally raising a shield or elevating feet.
     *
     * @agent gemini-4-neon
     */
    public data class EvadeHazard @JvmOverloads constructor(
        public val hazard: HazardKind,
        public val origin: Vec3,
        public val raiseShield: Boolean = false,
        public val elevate: Boolean = false,
    ) : CombatDecision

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
     * Escape an active cobweb, lava or box-in PvP [trap] before resuming movement or combat.
     *
     * @agent gemini-4-neon
     */
    public data class EscapeTrap(public val trap: TrapSituation) : CombatDecision

    /**
     * Consume a pre-combat or mid-combat [buff] from inventory [slot] while maintaining distance from [threat].
     *
     * @agent gemini-4-neon
     */
    public data class ApplyBuff @JvmOverloads constructor(
        public val buff: BuffKind,
        public val slot: Int,
        public val threat: Player? = null,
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
 * PvP threat assessment, crystal/anchor/mace hazard defense, combat-tag discipline, automatic offhand totem restock
 * and pearl disengagement for SMP play.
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
     * Evaluates active PvP traps (cobwebs, lava, box-ins), nearby burst hazards (crystals, charged anchors, diving
     * mace attackers), enemy players, recent [attacker], pre-combat/mid-combat buffs, gear advantage, totem reserve,
     * heart count and combat tag.
     */
    @JvmStatic
    @JvmOverloads
    public fun assess(
        agent: Agent,
        senses: Senses,
        options: Options,
        attacker: Player?,
        criticalTotemReserve: Boolean = false,
        ownBasePos: BlockPos? = null,
    ): CombatDecision {
        val player = agent.body.player
        val threat = nearestThreat(agent, senses, attacker)
        return assessUrgent(agent, senses, options, threat, criticalTotemReserve, ownBasePos)
            ?: selectCombatBuffDecision(player, senses, threat, criticalTotemReserve)
            ?: assessEngagement(agent, senses, threat)
    }

    private fun assessUrgent(
        agent: Agent,
        senses: Senses,
        options: Options,
        threat: Player?,
        criticalTotemReserve: Boolean,
        ownBasePos: BlockPos?,
    ): CombatDecision? {
        val trap = TrapEscape.detect(agent, senses, threat != null || senses.isCombatTagged, ownBasePos)
        if (trap != null) return CombatDecision.EscapeTrap(trap)
        val player = agent.body.player
        val heartsCritical = options.mode == Mode.LIFESTEAL &&
            (senses.hearts ?: Int.MAX_VALUE) <= options.lifesteal.criticalHearts
        if (threat != null && (heartsCritical || criticalTotemReserve)) {
            val canPearl = canPearlFrom(player, threat)
            if (!canPearl && player.health <= PRESSURE_HEALTH && player.absorptionAmount <= 0f) {
                CombatBuffs.selectBuff(player, underPressure = true)?.let {
                    return CombatDecision.ApplyBuff(it.first, it.second, threat)
                }
            }
            val reason = if (heartsCritical) "critical hearts" else "critical totem reserve"
            return CombatDecision.Flee(threat, canPearl, reason)
        }
        return PvpHazards.detect(agent, senses, threat)
    }

    private fun assessEngagement(agent: Agent, senses: Senses, threat: Player?): CombatDecision {
        if (threat == null) {
            return if (senses.isCombatTagged) CombatDecision.HoldOutTag(senses.combatTagTicks) else CombatDecision.Clear
        }
        val player = agent.body.player
        val own = GearScore.own(player)
        val enemy = GearScore.of(threat)
        val cornered = isCornered(agent)
        val outmatched = own.score < enemy.score * OUTMATCHED_RATIO ||
            (player.health <= LOW_HEALTH && countTotems(player) == 0) ||
            (cornered && player.health <= CORNERED_HEALTH)
        return if (outmatched) {
            CombatDecision.Flee(threat, canPearlFrom(player, threat), if (cornered) "cornered" else "outmatched")
        } else {
            CombatDecision.Fight(threat)
        }
    }

    private fun canPearlFrom(player: Player, threat: Player): Boolean =
        player.inventory.countItem(Items.ENDER_PEARL) > 0 &&
            !player.cooldowns.isOnCooldown(Items.ENDER_PEARL) &&
            player.distanceTo(threat) <= PEARL_TRIGGER_RANGE

    /**
     * Total totems of undying carried across main inventory and offhand.
     */
    @JvmStatic
    public fun countTotems(player: Player): Int = player.inventory.countItem(Items.TOTEM_OF_UNDYING)

    /**
     * Moves a totem of undying into the offhand when carried and not already equipped; returns whether the offhand
     * holds a totem afterwards.
     */
    @JvmStatic
    public fun ensureOffhandTotem(agent: Agent): Boolean {
        val inventory = agent.body.player.inventory
        if (inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)) return true
        return restockOffhandTotem(agent)
    }

    /**
     * Swaps a carried totem of undying from main inventory into the offhand when the offhand does not currently hold
     * one; returns true only when a totem was newly moved into the offhand.
     */
    @JvmStatic
    public fun restockOffhandTotem(agent: Agent): Boolean {
        val inventory = agent.body.player.inventory
        if (inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)) return false
        val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            inventory.getItem(it).`is`(Items.TOTEM_OF_UNDYING)
        } ?: return false
        agent.body.swapWithOffhand(slot)
        return true
    }

    /**
     * Applies one tick of evading a modern PvP burst [hazard]: disengages melee, ensures an offhand totem, moves out
     * of blast or drop exposure, elevates feet against end crystals or raises a shield against a diving mace attacker.
     */
    @JvmStatic
    public fun evadeStep(agent: Agent, hazard: CombatDecision.EvadeHazard) {
        agent.skills.fight?.disengage()
        if (!hazard.raiseShield || !agent.body.player.inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.SHIELD)) {
            ensureOffhandTotem(agent)
        }
        PvpHazards.evade(agent, hazard)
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
     * Applies one tick of consuming a combat [decision] buff while stepping back from [CombatDecision.ApplyBuff.threat].
     */
    @JvmStatic
    public fun buffStep(agent: Agent, decision: CombatDecision.ApplyBuff): Boolean {
        agent.skills.fight?.disengage()
        ensureOffhandTotem(agent)
        decision.threat?.let { threat ->
            val player = agent.body.player
            val delta = player.position().subtract(threat.position()).multiply(1.0, 0.0, 1.0)
            val away = if (delta.lengthSqr() >= 1.0E-4) delta.normalize() else Vec3(1.0, 0.0, 0.0)
            agent.walkTo(player.position().add(away.scale(6.0)), 1.0)
        }
        return CombatBuffs.applyBuffStep(agent, decision.buff, decision.slot)
    }

    /**
     * Applies one tick of holding out an active combat tag with no immediate opponent in melee range.
     */
    @JvmStatic
    public fun holdOutTag(agent: Agent) {
        agent.skills.fight?.disengage()
        ensureOffhandTotem(agent)
    }

    private fun selectCombatBuffDecision(
        player: Player,
        senses: Senses,
        threat: Player?,
        criticalTotemReserve: Boolean,
    ): CombatDecision.ApplyBuff? {
        val underPressure = criticalTotemReserve ||
            (senses.isCombatTagged && player.health <= PRESSURE_HEALTH) ||
            (threat != null && player.health <= PRESSURE_HEALTH)
        val engaging = threat != null
        if (!underPressure && !engaging) return null
        val enemyCarriesFire = threat != null && (
            threat.mainHandItem.`is`(Items.LAVA_BUCKET) ||
                threat.offhandItem.`is`(Items.LAVA_BUCKET) ||
                threat.mainHandItem.`is`(Items.FLINT_AND_STEEL)
            )
        val picked = CombatBuffs.selectBuff(
            player = player,
            inLavaOrFire = false,
            underPressure = underPressure,
            engaging = engaging,
            enemyCarriesFire = enemyCarriesFire,
        ) ?: return null
        return CombatDecision.ApplyBuff(picked.first, picked.second, threat)
    }

    private fun isCornered(agent: Agent): Boolean {
        val level = agent.body.level
        val feet = agent.body.player.blockPosition()
        val blockedSides = Direction.Plane.HORIZONTAL.count { dir ->
            val side = feet.relative(dir)
            !level.getBlockState(side).getCollisionShape(level, side).isEmpty ||
                !level.getBlockState(side.above()).getCollisionShape(level, side.above()).isEmpty
        }
        return blockedSides >= 3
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
        ) ?: fallbackCornerPearl(player, threat)
        agent.body.hold(slot)
        agent.body.look(rotation, LookPurpose.AIM)
        agent.body.useItem(InteractionHand.MAIN_HAND)
        agent.body.swing(InteractionHand.MAIN_HAND)
        agent.body.releaseHotbarSlot()
        return true
    }

    private fun fallbackCornerPearl(player: Player, threat: Player): ViewRotation {
        val away = player.position().subtract(threat.position()).multiply(1.0, 0.0, 1.0)
        val dir = if (away.lengthSqr() >= 1.0E-4) away.normalize() else Vec3(1.0, 0.0, 0.0)
        val yRot = Math.toDegrees(atan2(-dir.x, dir.z)).toFloat()
        return ViewRotation(yRot, -28f)
    }

    private const val CORNERED_HEALTH = 12f
    private const val PRESSURE_HEALTH = 14f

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
