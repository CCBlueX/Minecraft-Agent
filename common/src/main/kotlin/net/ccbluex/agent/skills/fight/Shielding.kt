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

/**
 * Shield, axe and totem: raising the own shield, breaking the target's, and a new totem after a pop.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal object Shielding {

    /**
     * Vanilla keeps an axed shield down for 5 seconds; a little less so the fighter is not late.
     */
    const val STUN_TICKS = 95

    fun hasShield(fight: BuiltInFight): Boolean =
        fight.hands.offHand.isOf(Items.SHIELD) || fight.hands.has { it.isOf(Items.SHIELD) }

    fun shieldReady(fight: BuiltInFight): Boolean {
        return !fight.player.cooldowns.isOnCooldown(Items.SHIELD)
    }

    /**
     * Raises a shield from the off hand, or from the inventory in the main hand; false without one.
     */
    fun raise(fight: BuiltInFight): Boolean {
        if (fight.hands.offHand.isOf(Items.SHIELD)) return fight.body.startUsingItem(InteractionHand.OFF_HAND)
        if (!fight.hands.hold { it.isOf(Items.SHIELD) }) return false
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

    fun holdsAxe(fight: BuiltInFight): Boolean = fight.hands.mainHand.isAxe || fight.hands.has { it.isAxe }

    fun holdAxe(fight: BuiltInFight): Boolean = fight.hands.hold { it.isAxe }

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
        fight.hands.offHand.isEmpty && fight.hands.has { it.isOf(Items.TOTEM_OF_UNDYING) }

    override fun begin(fight: BuiltInFight) {
        equipAt = fight.tick + fight.random.nextInt(3, 11) + fight.slow(0, 15)
    }

    override fun tick(fight: BuiltInFight): Boolean {
        if (fight.tick < equipAt) return true
        fight.hands.find { it.isOf(Items.TOTEM_OF_UNDYING) }?.let(fight.body::swapWithOffhand)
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

    /** @agent gemini-4-neon */
    override fun can(fight: BuiltInFight): Boolean =
        Shielding.hasShield(fight) && Shielding.shieldReady(fight) && inThreatRange(fight) && wanted(fight)

    private fun inThreatRange(fight: BuiltInFight): Boolean =
        fight.distance() <= MELEE_RANGE ||
            fight.flankers.any { fight.reachDistance(it) <= MELEE_RANGE } ||
            Shielding.incomingArrow(fight) ||
            Shielding.closeBowThreat(fight)

    private fun wanted(fight: BuiltInFight): Boolean {
        if (always) return fight.tick >= fight.stunUntil
        val target = fight.target ?: return false
        val readyToHit = fight.cpsMode || fight.body.attackStrength >= fight.striking.threshold - DROP_MARGIN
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
        if (readyToHit || !fight.hands.offHand.isOf(Items.SHIELD)) return false
        val starting = !fight.body.isUsingItem
        val tooCharged = starting && !fight.cpsMode && fight.body.attackStrength >= MELEE_START_MAX_CHARGE
        if (tooCharged) return false
        val maxRange = if (starting) MELEE_START_RANGE else MELEE_RANGE
        return threatFrom(fight, target, fight.distance(), maxRange) ||
            fight.flankers.any { threatFrom(fight, it, fight.reachDistance(it), maxRange) }
    }

    private fun threatFrom(fight: BuiltInFight, entity: LivingEntity, distance: Double, maxRange: Double): Boolean {
        val axed = fight.skillLevel == SkillLevel.HARD && entity.mainHandItem.isAxe
        return distance <= maxRange && !axed && Shielding.facesMe(fight, entity, FACING)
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
        fight.body.releaseUsingItem()
        fight.hands.holdPrimary()
    }

    private companion object {
        const val MELEE_RANGE = 6.0
        const val MELEE_START_RANGE = 5.5
        const val MELEE_START_MAX_CHARGE = 0.60f
        const val DROP_MARGIN = 0.04
        const val FACING = 55.0
    }
}

/**
 * The target blocks: switches to the axe, lands the disabling hit while keeping the axe held through the tick, then
 * records the shield stun window before returning to the primary weapon.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class ShieldBreak : Technique(Skill.SHIELD_BREAK, 80, 6) {

    private var struck = false
    private var confirmTicks = 0

    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        return Shielding.targetBlocking(fight) && Shielding.holdsAxe(fight) && fight.inReach(target) &&
            fight.aimedAt(target) && fight.hasLineOfSight(target)
    }

    /** @agent gemini-4-neon */
    override fun begin(fight: BuiltInFight) {
        if (fight.body.isUsingItem) fight.body.releaseUsingItem()
        Shielding.holdAxe(fight)
        struck = false
        confirmTicks = 0
        fight.attackHeld = true
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (!struck) return strikeWithAxe(fight, target)
        if (!Shielding.targetBlocking(fight)) {
            fight.stunUntil = fight.tick + Shielding.STUN_TICKS
            return false
        }
        return ++confirmTicks < CONFIRM_TICKS
    }

    private fun strikeWithAxe(fight: BuiltInFight, target: LivingEntity): Boolean {
        Shielding.holdAxe(fight)
        if (!fight.inReach(target)) return false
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
