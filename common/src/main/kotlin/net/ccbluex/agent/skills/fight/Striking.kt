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

import net.ccbluex.agent.navigation.picks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Items
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * The fighter's clicks: when the next hit is ready (a click rate under 1.8 rules, the attack charge otherwise), crit
 * jumps, misses, the return hit after taking one, and noticing which hits landed for the tally and the w-tap.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Striking(private val fight: BuiltInFight) {

    private class Pending(val entity: LivingEntity, val at: Long, val life: Double, var hurtTime: Int)

    var lastAttack = Long.MIN_VALUE / 2
        private set
    var nextAttack = 0L
    private var swingAfter = 0L

    /**
     * The attack charge the next hit waits for under 1.9 rules.
     */
    var threshold = fight.skillLevel.strength
        private set
    private var wantCrit = false
    private var critJump = false
    private var critJumpAt = 0L

    /**
     * How much shorter than the difficulty's longest swing the next one is.
     */
    var reachSlack = 0.0
        private set

    /**
     * Until when the fighter hits straight back after taking a hit.
     */
    var hitBackUntil = 0L

    private var pending: Pending? = null

    private val body get() = fight.body
    private val player get() = fight.player

    /** @agent gemini-4-neon */
    fun attack(target: LivingEntity) {
        val tick = fight.tick
        if (critJump && player.onGround() && tick - critJumpAt > CRIT_LAND_TICKS) critJump = false
        val cpsMode = fight.cpsMode
        val strength = body.attackStrength.toDouble()
        val distance = fight.reachDistance(target)
        val wantAirCrit = shouldDropSprintForCrit(target, distance, strength, cpsMode)
        if (wantAirCrit) fight.sprint = false
        if (tryHitBack(target, tick, strength, cpsMode)) return
        if (tryCritJump(target = target, distance = distance, tick = tick, strength = strength, cpsMode = cpsMode)) {
            return
        }
        if (waitingForFall(target, strength, cpsMode)) return
        val ready = if (cpsMode) tick >= nextAttack else strength >= threshold || lethalEarlyReady(target, strength)
        if (!ready || tick < swingAfter || isInvulnerable(target, cpsMode) || !canHit(target)) return
        if (wantAirCrit || critJump && !cpsMode) fight.sprint = false
        fight.footwork.releaseBlockHit()
        swingOrMiss(target)
    }

    /**
     * Releases sprint a tick before landing an airborne melee swing so the server sees `!isSprinting` on the strike
     * tick and awards the 1.5x critical hit instead of canceling it.
     *
     * @agent gemini-4-neon
     */
    private fun shouldDropSprintForCrit(
        target: LivingEntity,
        distance: Double,
        strength: Double,
        cpsMode: Boolean,
    ): Boolean {
        if (cpsMode || player.onGround() || !fight.rules.crits) return false
        val mainHand = fight.hands.mainHand
        if (!mainHand.isSword && !mainHand.isAxe) return false
        if (fight.rules.guardsEdges &&
            EdgeGuard.canKnockOffTarget(fight.body.level, player.position(), target.position())
        ) {
            return false
        }
        val fallingSoon = player.deltaMovement.y < CRIT_SPRINT_DROP_VY
        val almostCharged = strength >= threshold - CRIT_SPRINT_DROP_MARGIN
        val enclosed = isEnclosedArena()
        val worthCrit = critJump || fight.flankers.isNotEmpty() && enclosed && fallingSoon
        return worthCrit && almostCharged && distance <= fight.swingReach() + 1.2
    }

    private fun isEnclosedArena(): Boolean = !fight.rules.guardsEdges ||
        EdgeGuard.nearestVoidDistance(fight.body.level, player.position(), ENCLOSED_SCAN) >= ENCLOSED_SCAN

    private fun critFinish(target: LivingEntity): Boolean {
        val hp = life(target)
        return hp > LETHAL_MELEE_HP && hp <= CRIT_FINISH_HP
    }

    /**
     * Allows a partial-charge 1.9+ swing when its post-armor damage is already guaranteed to finish [target].
     *
     * @agent gemini-4-neon
     */
    private fun lethalEarlyReady(target: LivingEntity, strength: Double): Boolean {
        if (fight.skillLevel.technique < 0.5 || strength < EARLY_LETHAL_MIN_CHARGE) return false
        val mainHand = fight.hands.mainHand
        if (!mainHand.isSword && !mainHand.isAxe || target.offhandItem.isOf(Items.TOTEM_OF_UNDYING)) return false
        val base = mainHand.computeAttribute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND)
        val armored = ARMOR_SLOTS.any { !target.getItemBySlot(it).isEmpty }
        val expected = base * (0.2 + strength * strength * 0.8) * if (armored) 0.25 else 1.0
        return expected >= life(target) + 0.5
    }

    private fun tryHitBack(target: LivingEntity, tick: Long, strength: Double, cpsMode: Boolean): Boolean {
        if (cpsMode || tick > hitBackUntil || strength < SPRINT_HIT) return false
        if (fight.flankers.isNotEmpty() && !lethalEarlyReady(target, strength)) return false
        if (tick < swingAfter || isInvulnerable(target, cpsMode) || !canHit(target)) return false
        hitBackUntil = 0
        critJump = false
        fight.footwork.releaseBlockHit()
        swingOrMiss(target)
        return true
    }

    /**
     * Under 1.9+ rules, swinging into invulnerability frames resets attack charge for zero damage and zero knockback.
     *
     * @agent gemini-4-neon
     */
    private fun isInvulnerable(target: LivingEntity, cpsMode: Boolean): Boolean {
        if (cpsMode || fight.skillLevel.technique < 0.5) return false
        val lead = (body.latencyMillis / 50).coerceAtMost(2)
        return target.hurtTime > lead
    }

    private fun tryCritJump(
        target: LivingEntity,
        distance: Double,
        tick: Long,
        strength: Double,
        cpsMode: Boolean,
    ): Boolean {
        if (!canStartCrit(target, distance, strength, cpsMode)) return false
        val outnumberedCrit = !cpsMode && fight.flankers.isNotEmpty() &&
            (fight.hands.mainHand.isSword || fight.hands.mainHand.isAxe) && isEnclosedArena()
        if (!cpsMode && (wantCrit || outnumberedCrit) && strength >= threshold - CRIT_EARLY) {
            startCritJump(tick)
            return true
        }
        if (cpsMode && fight.random.nextDouble() < fight.critChance * CPS_CRIT_SHARE) startCritJump(tick)
        return false
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun canStartCrit(target: LivingEntity, distance: Double, strength: Double, cpsMode: Boolean): Boolean {
        if (isUrgentStrike(target, distance)) return false
        val grounded = player.onGround() && !fight.sneak && !fight.footwork.isCornered
        val mainHand = fight.hands.mainHand
        val enclosed = isEnclosedArena()
        val flanked = fight.flankers.any { Aiming.horizontal(player.position(), it.position()) < FLANK_CRIT_RANGE }
        val edgeRisk = fight.rules.guardsEdges && !enclosed && (
            !mainHand.isSword && !mainHand.isAxe ||
                EdgeGuard.nearestVoidDistance(fight.body.level, player.position(), EDGE_CRIT_SCAN) < EDGE_CRIT_MIN ||
                EdgeGuard.canKnockOffTarget(fight.body.level, player.position(), target.position())
            )
        val preReach = distance >= fight.swingReach() + 0.15 && strength < threshold - 0.05
        val outnumberedWindow = !cpsMode && enclosed && fight.flankers.isNotEmpty() &&
            (mainHand.isSword || mainHand.isAxe) && (critFinish(target) || preReach)
        val safeWindow = cpsMode ||
            target.hurtTime >= CRIT_SAFE_HURT ||
            !Shielding.facesMe(fight, target, CRIT_FACE_DEGREES) ||
            outnumberedWindow
        val critRange = if (cpsMode) fight.maxReach() + 1.5 else fight.swingReach() + MODERN_CRIT_MARGIN
        val ready = fight.rules.crits && !critJump && grounded && distance < critRange
        return ready && !flanked && !edgeRisk && safeWindow
    }

    private fun isUrgentStrike(target: LivingEntity, distance: Double): Boolean {
        val mainHand = fight.hands.mainHand
        val lethal = (mainHand.isSword || mainHand.isAxe) && life(target) <= LETHAL_MELEE_HP
        val selfLow = player.health <= LOW_SELF_HP && distance <= fight.swingReach() + 1.0
        return lethal || selfLow
    }

    private fun waitingForFall(target: LivingEntity, strength: Double, cpsMode: Boolean): Boolean {
        if (cpsMode || !critJump || player.onGround()) return false
        if (strength >= threshold && canHit(target)) {
            val contested = target.hurtTime == 0 &&
                Shielding.facesMe(fight, target, CRIT_FACE_DEGREES) &&
                player.deltaMovement.y > CRIT_RISE_ABORT
            if (isUrgentStrike(target, fight.reachDistance(target)) || contested) return false
        }
        return player.deltaMovement.y >= 0 || player.fallDistance <= 0
    }

    private fun canHit(target: LivingEntity): Boolean =
        fight.inReach(target) && fight.aimedAt(target) && fight.hasLineOfSight(target) &&
            fight.navigator.canHit(target) && body.picks(target, fight.maxReach() + 3.0)

    private fun startCritJump(tick: Long) {
        fight.jump = true
        critJump = true
        critJumpAt = tick
    }

    private fun swingOrMiss(target: LivingEntity) {
        if (fight.random.nextDouble() < fight.skillLevel.miss) miss() else strike(target)
    }

    /**
     * A swing into the air: the click is spent like a hit's.
     */
    private fun miss() {
        val tick = fight.tick
        body.swing(InteractionHand.MAIN_HAND)
        lastAttack = tick
        nextAttack = tick + interval()
        if (!fight.cpsMode) swingAfter = tick + MISS_COOLDOWN
        wantCrit = false
        critJump = false
        reachSlack = fight.random.nextDouble() * fight.skillLevel.spread
    }

    /**
     * Hits [entity] with what the main hand holds, as a click does; nothing when a block stands in between
     * ([net.ccbluex.agent.navigation.Navigator.canHit]) or the look the server has misses its hitbox, which
     * anticheats flag.
     */
    fun strike(entity: Entity) {
        if (!fight.navigator.canHit(entity) || !body.picks(entity, fight.maxReach() + 3.0)) return
        val tick = fight.tick
        val living = entity as? LivingEntity
        if (living != null && (living === fight.target || living in fight.flankers)) {
            pending = Pending(living, tick, life(living), living.hurtTime)
        }
        body.attack(entity)
        lastAttack = tick
        nextAttack = tick + interval()
        threshold = min(1.0, fight.skillLevel.strength + fight.random.nextGaussian() * THRESHOLD_NOISE)
        wantCrit = fight.random.nextDouble() < fight.critChance
        critJump = false
        reachSlack = fight.random.nextDouble() * fight.skillLevel.spread
        watchLanding()
    }

    /**
     * A hurt animation starting on the target soon after the strike is a landed hit.
     */
    fun watchLanding() {
        val hit = pending ?: return
        if (fight.tick - hit.at > LANDING_TICKS || !hit.entity.isAlive && hit.entity.hurtTime == 0) {
            pending = null
            return
        }
        if (hit.entity.hurtTime > hit.hurtTime) {
            pending = null
            fight.tally.hit(max(0.0, hit.life - life(hit.entity)))
            if (fight.random.nextDouble() < fight.wtapChance) fight.footwork.startWtap()
            return
        }
        hit.hurtTime = hit.entity.hurtTime
    }

    /**
     * Whether the next hit is still well off: the charge far below what the fighter waits for, or its next click.
     */
    fun charging(): Boolean =
        if (fight.cpsMode) fight.tick < nextAttack - 2 else body.attackStrength < threshold - CHARGING_MARGIN

    /**
     * Clicks the next attack now, for a return hit under 1.8 rules.
     */
    fun clickNow() {
        nextAttack = min(nextAttack, fight.tick)
    }

    private fun interval(): Long = interval(fight.cps, fight.random.nextGaussian())

    companion object {
        /**
         * Sprint hits and crits need this much attack charge.
         */
        const val SPRINT_HIT = 0.848
        private const val CRIT_EARLY = 0.25
        private const val CRIT_SPRINT_DROP_VY = 0.14
        private const val CRIT_SPRINT_DROP_MARGIN = 0.22
        private const val CRIT_FINISH_HP = 9.5
        private const val EARLY_LETHAL_MIN_CHARGE = 0.45
        private val ARMOR_SLOTS = arrayOf(
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
        )
        private const val MODERN_CRIT_MARGIN = 0.95
        private const val CRIT_LAND_TICKS = 3
        private const val CPS_CRIT_SHARE = 0.08
        private const val MISS_COOLDOWN = 10
        private const val THRESHOLD_NOISE = 0.03
        private const val CHARGING_MARGIN = 0.3
        private const val FLANK_CRIT_RANGE = 4.3
        private const val ENCLOSED_SCAN = 16.0
        private const val EDGE_CRIT_SCAN = 5.5
        private const val EDGE_CRIT_MIN = 4.5
        private const val LETHAL_MELEE_HP = 5.0
        private const val LOW_SELF_HP = 6f
        private const val CRIT_SAFE_HURT = 3
        private const val CRIT_FACE_DEGREES = 65.0
        private const val CRIT_RISE_ABORT = 0.08
        private const val LANDING_TICKS = 10
        private const val INTERVAL_NOISE = 0.2

        /**
         * Ticks to the next click at [cps], spread by [gaussian] (a standard normal draw); at least one.
         */
        fun interval(cps: Double, gaussian: Double): Long =
            max(1L, (20 / max(0.1, cps) * (1 + gaussian * INTERVAL_NOISE)).roundToLong())

        fun life(entity: LivingEntity): Double = (entity.health + entity.absorptionAmount).toDouble()
    }
}
