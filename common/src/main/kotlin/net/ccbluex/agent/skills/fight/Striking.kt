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
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.baseAttackSpeed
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

    var lastAttack = Long.MIN_VALUE / 2
        private set
    var nextAttack = 0L
    private var swingAfter = 0L

    private var wantedCharge = fight.skillLevel.strength

    /**
     * The attack charge the next hit waits for under 1.9 rules, at least what the held weapon needs.
     */
    val threshold: Double get() = maxOf(wantedCharge, fight.hands.mainHand.minimumAttackCharge.toDouble())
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

    private var landing: Landing? = null

    private val body get() = fight.body
    private val player get() = fight.player

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun attack(target: LivingEntity) {
        val tick = fight.tick
        if (critJump && player.onGround() && tick - critJumpAt > CRIT_LAND_TICKS) critJump = false
        val cpsMode = fight.cpsMode
        val strength = body.attackStrength.toDouble()
        val distance = fight.reachDistance(target)
        val wantAirCrit = shouldDropSprintForCrit(target, distance, strength, cpsMode)
        if (wantAirCrit) fight.sprint = false
        if (tryCritJump(target = target, distance = distance, tick = tick, strength = strength, cpsMode = cpsMode)) {
            return
        }
        if (waitingForFall(target, strength, cpsMode)) return
        val isUsing = body.isUsingItem
        val ready = if (cpsMode) tick + (if (isUsing) 1 else 0) >= nextAttack else isCharged(isUsing)
        if (!ready || tick < swingAfter || isInvulnerable(target, cpsMode) || !canHit(target)) return
        if (isUsing) return fight.releaseItem()
        if (wantAirCrit || critJump && !cpsMode) fight.sprint = false
        swingOrMiss(target)
    }

    /**
     * Whether the charge is what the next hit waits for, now or [inTick] with the one the next tick adds.
     *
     * @agent claude-opus-5-6
     */
    fun isCharged(inTick: Boolean): Boolean {
        val gain = if (inTick) fight.hands.mainHand.attackSpeed(player.baseAttackSpeed) / 20 else 0.0
        return body.attackStrength + gain >= threshold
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
        if (!mainHand.isBlade) return false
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

    /**
     * Under 1.9+ rules, swinging into invulnerability frames resets attack charge for zero damage and zero knockback.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun isInvulnerable(target: LivingEntity, cpsMode: Boolean): Boolean {
        if (cpsMode || fight.skillLevel.technique < 0.5) return false
        return target.hurtTime > fight.latencyTicks
    }

    /** @agent claude-opus-5-6 */
    private fun tryCritJump(
        target: LivingEntity,
        distance: Double,
        tick: Long,
        strength: Double,
        cpsMode: Boolean,
    ): Boolean {
        if (!canStartCrit(target, distance, cpsMode)) return false
        if (!cpsMode && wantCrit && strength >= threshold - CRIT_EARLY) {
            startCritJump(tick)
            return true
        }
        if (cpsMode && fight.random.nextDouble() < fight.critChance * CPS_CRIT_SHARE) startCritJump(tick)
        return false
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun canStartCrit(target: LivingEntity, distance: Double, cpsMode: Boolean): Boolean {
        val grounded = player.onGround() && !fight.sneak && !fight.footwork.isCornered
        val mainHand = fight.hands.mainHand
        val enclosed = isEnclosedArena()
        val flanked = fight.flankers.any { Aiming.horizontal(player.position(), it.position()) < FLANK_CRIT_RANGE }
        val edgeRisk = fight.rules.guardsEdges && !enclosed && (
            !mainHand.isBlade ||
                EdgeGuard.nearestVoidDistance(fight.body.level, player.position(), EDGE_CRIT_SCAN) < EDGE_CRIT_MIN ||
                EdgeGuard.canKnockOffTarget(fight.body.level, player.position(), target.position())
            )
        val safeWindow = cpsMode ||
            target.hurtTime >= CRIT_SAFE_HURT ||
            !Shielding.facesMe(fight, target, CRIT_FACE_DEGREES)
        val critRange = if (cpsMode) fight.maxReach() + 1.5 else fight.swingReach() + MODERN_CRIT_MARGIN
        val ready = fight.rules.crits && !mainHand.isPiercing && !critJump && grounded && distance < critRange
        return ready && !flanked && !edgeRisk && safeWindow
    }

    /** @agent claude-opus-5-6 */
    private fun waitingForFall(target: LivingEntity, strength: Double, cpsMode: Boolean): Boolean {
        if (cpsMode || !critJump || player.onGround()) return false
        if (strength >= threshold && canHit(target)) {
            val contested = target.hurtTime == 0 &&
                Shielding.facesMe(fight, target, CRIT_FACE_DEGREES) &&
                player.deltaMovement.y > CRIT_RISE_ABORT
            if (contested) return false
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
        val canMiss = !fight.hands.mainHand.isPiercing
        if (canMiss && fight.random.nextDouble() < fight.skillLevel.miss) miss() else strike(target)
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
            landing = Landing(living, tick)
        }
        body.attack(entity)
        lastAttack = tick
        nextAttack = tick + interval()
        wantedCharge = min(1.0, fight.skillLevel.strength + fight.random.nextGaussian() * THRESHOLD_NOISE)
        wantCrit = fight.random.nextDouble() < fight.critChance
        critJump = false
        reachSlack = fight.random.nextDouble() * fight.skillLevel.spread
        watchLanding()
    }

    /**
     * A hurt animation starting on the target soon after the strike is a landed hit.
     */
    fun watchLanding() {
        val hit = landing ?: return
        hit.damage()?.let { damage ->
            fight.tally.hit(damage)
            if (fight.random.nextDouble() < fight.wtapChance) fight.footwork.startWtap()
        }
        if (hit.isOver(fight.tick)) landing = null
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
        private const val CRIT_SAFE_HURT = 3
        private const val CRIT_FACE_DEGREES = 65.0
        private const val CRIT_RISE_ABORT = 0.08
        private const val INTERVAL_NOISE = 0.2

        /**
         * Ticks to the next click at [cps], spread by [gaussian] (a standard normal draw); at least one.
         */
        fun interval(cps: Double, gaussian: Double): Long =
            max(1L, (20 / max(0.1, cps) * (1 + gaussian * INTERVAL_NOISE)).roundToLong())

        fun life(entity: LivingEntity): Double = (entity.health + entity.absorptionAmount).toDouble()
    }
}
