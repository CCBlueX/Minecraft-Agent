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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.AbstractArrow
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Items
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.roundToInt

/**
 * Shield, axe and totem: raising the own shield, breaking the target's, and a new totem after a pop.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal object Shielding {

    /**
     * After a hit that broke the target's shield: it stays down for as long as the held weapon keeps it, a little less
     * so the fighter is not late.
     *
     * @agent claude-opus-5-6
     */
    fun stun(fight: BuiltInFight, ticks: Int) {
        fight.stunUntil = fight.tick + ticks - 5
    }

    /**
     * How many ticks a hit with the held item disables what [target] blocks with; 0 when it does not.
     *
     * @agent claude-opus-5-6
     */
    fun stunTicks(fight: BuiltInFight, target: LivingEntity): Int =
        (fight.hands.mainHand.disableBlockingTicks * target.useItem.disableCooldownScale).roundToInt()

    /**
     * Whether the target blocks with what a hit can disable.
     *
     * @agent claude-opus-5-6
     */
    fun canStun(fight: BuiltInFight): Boolean =
        targetBlocking(fight) && (fight.target?.useItem?.disableCooldownScale ?: 0f) > 0f

    /** @agent claude-opus-5-6 */
    fun shieldReady(fight: BuiltInFight): Boolean {
        val offHand = fight.hands.offHand
        if (!offHand.blocksAttacks) return fight.hands.hasReady { it.blocksAttacks }
        return !fight.player.cooldowns.isOnCooldown(offHand)
    }

    /**
     * Raises a shield from the off hand, or from the inventory in the main hand; false without one.
     */
    fun raise(fight: BuiltInFight): Boolean {
        if (fight.hands.offHand.blocksAttacks) return fight.body.startUsingItem(InteractionHand.OFF_HAND)
        if (!fight.hands.hold { it.blocksAttacks }) return false
        return fight.body.startUsingItem(InteractionHand.MAIN_HAND)
    }

    fun targetBlocking(fight: BuiltInFight): Boolean = fight.target?.isBlocking == true

    /**
     * Whether [entity] looks at the fighter within [degrees].
     *
     * @agent gemini-4-neon
     */
    fun facesMe(fight: BuiltInFight, entity: LivingEntity, degrees: Double): Boolean {
        val towards = fight.player.eyePosition.subtract(entity.eyePosition)
        if (towards.lengthSqr() < 1.0E-4) return true
        val cos = entity.getViewVector(1f).dot(towards.normalize()).coerceIn(-1.0, 1.0)
        return acos(cos) * (180.0 / PI) <= degrees
    }

    /**
     * Whether a flying arrow is heading towards the fighter within [ARROW_RANGE], with enough lead time for the
     * 5-tick shield raise delay.
     *
     * @agent gemini-4-neon
     */
    fun incomingArrow(fight: BuiltInFight): Boolean {
        val player = fight.player
        val box = player.boundingBox.inflate(ARROW_RANGE)
        return fight.body.level.getEntitiesOfClass(AbstractArrow::class.java, box).any { arrow ->
            if (arrow.owner === player || arrow.onGround() || arrow.deltaMovement.lengthSqr() < 1.0E-4) return@any false
            val toMe = player.eyePosition.subtract(arrow.position())
            val dist = toMe.length()
            if (dist < 1.0E-2) return@any true
            val dir = arrow.deltaMovement.normalize()
            val along = toMe.dot(dir)
            if (along <= 0.0) return@any false
            val missSq = toMe.lengthSqr() - along * along
            missSq <= ARROW_MISS_RADIUS_SQ && dir.dot(toMe.scale(1.0 / dist)) > 0.75
        }
    }

    /**
     * Whether the target or a flanker is actively drawing a bow close enough that raising a shield after release
     * would miss the 5-tick shield raise delay.
     *
     * @agent gemini-4-neon
     */
    fun closeBowThreat(fight: BuiltInFight): Boolean {
        val target = fight.target
        if (target != null && isCloseBowDraw(fight, target, fight.distance())) return true
        return fight.flankers.any { isCloseBowDraw(fight, it, fight.reachDistance(it)) }
    }

    private fun isCloseBowDraw(fight: BuiltInFight, entity: LivingEntity, distance: Double): Boolean =
        distance in BOW_PRE_GUARD_MIN..BOW_PRE_GUARD_MAX &&
            entity.isUsingItem &&
            entity.useItem.isOf(Items.BOW) &&
            facesMe(fight, entity, BOW_FACING) &&
            fight.hasLineOfSight(entity)

    /**
     * Holds what disables the shield of who blocks a hit with it; false without one.
     *
     * @agent claude-opus-5-6
     */
    fun holdShieldBreaker(fight: BuiltInFight): Boolean = fight.hands.hold { it.disableBlockingTicks > 0 }

    private const val ARROW_RANGE = 32.0
    private const val ARROW_MISS_RADIUS_SQ = 3.24
    private const val BOW_PRE_GUARD_MIN = 4.0
    private const val BOW_PRE_GUARD_MAX = 15.0
    private const val BOW_FACING = 40.0
}

/**
 * Puts a totem in the empty off hand, as after a pop, a moment later as a player's hotkey would.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Totem : Technique(Skill.TOTEM, 100, 0) {

    private var equipAt = 0L

    override val isDefensive: Boolean
        get() = true

    override fun can(fight: BuiltInFight): Boolean =
        fight.hands.offHand.isEmpty && fight.hands.has { it.protectsFromDeath }

    override fun begin(fight: BuiltInFight) {
        equipAt = fight.tick + fight.random.nextInt(3, 11) + fight.slow(0, 15)
    }

    override fun tick(fight: BuiltInFight): Boolean {
        if (fight.tick < equipAt) return true
        fight.hands.find { it.protectsFromDeath }?.let(fight.body::swapWithOffhand)
        return false
    }
}

/**
 * Raises the shield. Reactive: while an arrow is incoming, a bow draws close by, or an opponent closes in while the
 * fighter's own hit recharges, lowered in time to strike. Always ([Rules.alwaysGuard]): up whenever the shield works
 * and the target's shield is not stunned.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Guard(private val always: Boolean) : Technique(Skill.GUARD, 40, if (always) 0 else 2) {

    override val isDefensive: Boolean
        get() = true

    override val interruptible: Boolean
        get() = true

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun can(fight: BuiltInFight): Boolean =
        Shielding.shieldReady(fight) && inThreatRange(fight) && wanted(fight)

    private fun inThreatRange(fight: BuiltInFight): Boolean =
        fight.distance() <= MELEE_RANGE ||
            fight.flankers.any { fight.reachDistance(it) <= MELEE_RANGE } ||
            Shielding.incomingArrow(fight) ||
            Shielding.closeBowThreat(fight)

    /** @agent claude-opus-5-6 */
    private fun wanted(fight: BuiltInFight): Boolean {
        if (always) return fight.tick >= fight.stunUntil
        val target = fight.target ?: return false
        val readyToHit = fight.cpsMode || fight.striking.isCharged(inTick = true)
        val hitBack = fight.tick <= fight.striking.hitBackUntil &&
            (fight.cpsMode || fight.body.attackStrength >= Striking.SPRINT_HIT)
        if (hitBack || fight.inReach(target) && readyToHit) return false
        if (Shielding.incomingArrow(fight) || Shielding.closeBowThreat(fight)) return true
        return meleeThreat(fight, target, readyToHit)
    }

    private fun meleeThreat(fight: BuiltInFight, target: LivingEntity, readyToHit: Boolean): Boolean {
        // Melee-recharge guard requires an off-hand shield so swapping does not reset attack charge,
        // drops as soon as our strike is ready so sneak-speed never stalls closing reach,
        // and only starts while enough recharge remains for the 5-tick shield warmup to activate.
        if (readyToHit || !fight.hands.offHand.blocksAttacks) return false
        val starting = !fight.body.isUsingItem
        val tooCharged = starting && !fight.cpsMode && fight.body.attackStrength >= MELEE_START_MAX_CHARGE
        if (tooCharged) return false
        val maxRange = if (starting) MELEE_START_RANGE else MELEE_RANGE
        return threatFrom(fight, target, fight.distance(), maxRange) ||
            fight.flankers.any { threatFrom(fight, it, fight.reachDistance(it), maxRange) }
    }

    /** @agent claude-opus-5-6 */
    private fun threatFrom(fight: BuiltInFight, entity: LivingEntity, distance: Double, maxRange: Double): Boolean {
        val breaks = fight.skillLevel == SkillLevel.HARD && entity.mainHandItem.disableBlockingTicks > 0
        return distance <= maxRange && !breaks && Shielding.facesMe(fight, entity, FACING)
    }

    override fun begin(fight: BuiltInFight) {
        Shielding.raise(fight)
        fight.attackHeld = true
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        if (!Shielding.shieldReady(fight) || !inThreatRange(fight) || !wanted(fight)) return false
        if (!fight.body.isUsingItem) Shielding.raise(fight)
        fight.attackHeld = true
        return true
    }

    override fun end(fight: BuiltInFight) {
        fight.releaseItem()
        fight.hands.holdPrimary()
    }

    private companion object {
        const val MELEE_RANGE = 6.0
        const val MELEE_START_RANGE = 5.5
        const val MELEE_START_MAX_CHARGE = 0.60f
        const val FACING = 55.0
    }
}

/**
 * The target blocks: switches to what disables shields, an axe, lands the hit while keeping it held through the tick,
 * then records the shield stun window before returning to the primary weapon.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class ShieldBreak : Technique(Skill.SHIELD_BREAK, 80, 6) {

    private var struck = false
    private var stunTicks = 0
    private var confirmTicks = 0

    /** @agent claude-opus-5-6 */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        return Shielding.canStun(fight) && fight.hands.has { it.disableBlockingTicks > 0 } &&
            fight.inReach(target) && fight.aimedAt(target) && fight.hasLineOfSight(target)
    }

    /** @agent gemini-4-neon */
    override fun begin(fight: BuiltInFight) {
        Shielding.holdShieldBreaker(fight)
        struck = false
        confirmTicks = 0
        fight.attackHeld = true
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (!struck) return breakShield(fight, target)
        if (!Shielding.targetBlocking(fight)) {
            Shielding.stun(fight, stunTicks)
            return false
        }
        return ++confirmTicks < CONFIRM_TICKS
    }

    /** @agent claude-opus-5-6 */
    private fun breakShield(fight: BuiltInFight, target: LivingEntity): Boolean {
        Shielding.holdShieldBreaker(fight)
        if (!fight.inReach(target)) return false
        stunTicks = Shielding.stunTicks(fight, target)
        fight.strike(target)
        struck = true
        confirmTicks = 0
        return true
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    private companion object {
        const val CONFIRM_TICKS = 2
    }
}
