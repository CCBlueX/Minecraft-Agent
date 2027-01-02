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

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.skills.isGoldenApple
import net.ccbluex.agent.skills.shoot.AimControl
import net.ccbluex.agent.skills.shoot.Clearance
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * Bow, rod, throwables and pearls: everything the fighter shoots or throws at its target.
 *
 * @agent claude-opus-5-5
 */
internal object Ranged {

    fun bowLoaded(fight: BuiltInFight): Boolean {
        val slot = fight.hands.find { it.isOf(Items.BOW) } ?: return false
        return fight.hands.stack(slot).enchantLevel(Enchantments.INFINITY) > 0 ||
            fight.hands.has { it.isOf(Items.ARROW) }
    }

    fun throwable(stack: ItemStack): Boolean =
        stack.isOf(Items.SNOWBALL) || stack.isOf(Items.EGG) || stack.isOf(Items.BLUE_EGG) ||
            stack.isOf(Items.BROWN_EGG) || stack.isOf(Items.WIND_CHARGE)
}

/**
 * Draws the bow on a target out of melee range and shoots where it will be, once the body has turned that way. A shot
 * at a player also waits until the [AimControl] of the fight is sure where to aim, as long as the fighter has the
 * patience. It does not wait for a likely hit, which would cost more hits than it brings.
 *
 * @agent claude-opus-5-5
 */
internal class Bow : Technique(Skill.BOW, 20, 30) {

    private var since = 0L
    private var draw = 0
    private var shot = false

    /**
     * Where to look for an arrow at [aimedAt] that leaves next tick, without the noise of the hand.
     */
    private var view: ViewRotation? = null
    private var aimedAt: LivingEntity? = null

    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        val distance = fight.horizontalDistance()
        if (fight.cpsMode && Striking.life(target) <= 8.0 && distance < 15.0) return false
        return distance in MIN_RANGE..MAX_RANGE && fight.hasLineOfSight(target) && Ranged.bowLoaded(fight)
    }

    override fun begin(fight: BuiltInFight) {
        shot = false
        if (fight.hands.hold { it.isOf(Items.BOW) }) fight.body.startUsingItem(InteractionHand.MAIN_HAND)
        since = fight.tick
        draw = fight.slow(20, 40)
        aimedAt = null
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (target !== aimedAt) view = null
        aimedAt = target
        val elapsed = (fight.tick - since).toInt()
        val distance = fight.horizontalDistance()
        val flankerClose = fight.flankers.any {
            Aiming.horizontal(fight.player.position(), it.position()) < ABORT_RANGE
        }
        if (distance < ABORT_RANGE || flankerClose) {
            shootEarly(fight, target, elapsed)
            return false
        }
        if (!fight.cpsMode && fight.skillLevel.technique >= 0.5 && distance < 8.5 && safeBack(fight)) {
            fight.moveControlled = true
            fight.forward = -1f
        }
        val overdrawnTicks = elapsed - draw
        val isWaiting = overdrawnTicks < 0 || isWorthWaiting(fight, target, overdrawnTicks)
        val aim = (target as? Player)?.takeIf { overdrawnTicks >= -AIM_TICKS }
            ?.let { fight.aimControl?.aimAt(it, draw, Clearance.ANY) }
        val wanted = aim?.rotation ?: lead(fight, target, elapsed)
        view = wanted
        fight.lookAt(wanted, 2.0)
        if (isWaiting) return true
        fight.releaseItem()
        shot = true
        return false
    }

    /**
     * Lets go of a half drawn bow when someone comes close, if it points at [target].
     */
    private fun shootEarly(fight: BuiltInFight, target: LivingEntity, elapsed: Int) {
        val wanted = lead(fight, target, elapsed)
        fight.lookAt(wanted, BuiltInFight.FLICK)
        if (elapsed < 10 || !fight.aimed(wanted, 9.0)) return
        fight.releaseItem()
        shot = true
    }

    private fun lead(fight: BuiltInFight, target: LivingEntity, elapsed: Int): ViewRotation = Aiming.leadThrow(
        eye = fight.player.eyePosition, point = target.position().add(0.0, AIM_HEIGHT, 0.0),
        motion = fight.targetMotion(), speed = bowSpeed(elapsed), gravity = GRAVITY,
    )

    private fun bowSpeed(elapsed: Int): Double {
        val t = (elapsed.coerceAtMost(20) / 20.0)
        val power = ((t * t + t * 2.0) / 3.0).coerceIn(0.3, 1.0)
        return SPEED * power
    }

    private fun safeBack(fight: BuiltInFight): Boolean = !fight.rules.guardsEdges ||
        EdgeGuard.hasFloorAlong(
            fight.body.level, fight.player.position(), Footwork.heading(fight.yRot.toDouble()).scale(-1.0), 4.5,
        )

    private fun isWorthWaiting(fight: BuiltInFight, target: LivingEntity, overdrawnTicks: Int): Boolean {
        if (overdrawnTicks >= PATIENCE || !fight.body.isUsingItem) return false
        val view = view
        if (view == null || !fight.aimed(view, tolerance = 1.0 + 3.0 * fight.skillLevel.noise)) return true
        val aimControl = fight.aimControl
        return aimControl != null && target is Player && aimControl.canPredict(target) &&
            overdrawnTicks < PATIENCE * fight.personality.patience &&
            !aimControl.isSteady(target, draw, overdrawnTicks, view)
    }

    override fun end(fight: BuiltInFight) {
        fight.hands.holdPrimary()
        if (!shot && fight.body.isUsingItem && fight.hands.mainHand.isOf(Items.BOW)) fight.releaseItem()
    }

    private companion object {
        const val MIN_RANGE = 9.0
        const val MAX_RANGE = 45.0
        const val ABORT_RANGE = 5.0
        const val AIM_HEIGHT = 1.2

        /**
         * How many ticks before the bow is drawn the [AimControl] is asked where to aim, which takes it far longer than
         * a parabola.
         */
        const val AIM_TICKS = 3

        /**
         * How many ticks a drawn bow waits at most: for the body to turn, and in the hands of the most patient fighter
         * for a steady aim.
         */
        const val PATIENCE = 40

        /**
         * A fully drawn arrow, blocks a tick.
         */
        const val SPEED = 3.0
        const val GRAVITY = 0.05
    }
}

/**
 * At mid range: casts the rod at a vulnerable target to break its sprint, aborts immediately if the opponent enters
 * melee reach, and swaps back to the primary weapon as soon as the hook lands.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Rod : Technique(Skill.ROD, 30, 24) {

    private var out = false
    private var phaseAt = 0L
    private var startHurtTime = 0
    private var comboUntil = 0L

    /** @agent gemini-4-neon */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        if (!fight.player.onGround() || fight.body.isUsingItem || fight.player.fishing != null) return false
        if (target.hurtTime > 2 || fight.cpsMode && fight.tick < comboUntil) return false
        if (fight.cpsMode && Striking.life(target) <= 6.0) return false
        val distance = fight.horizontalDistance()
        if (!fight.cpsMode && distance < MODERN_MIN_RANGE && fight.body.attackStrength >= 0.5f) return false
        val flankerClose = fight.flankers.any {
            Aiming.horizontal(fight.player.position(), it.position()) < fight.swingReach() + ABORT_MARGIN
        }
        val maxRange = if (fight.cpsMode) CPS_MAX_RANGE else MAX_RANGE
        return !flankerClose && distance in MIN_RANGE..maxRange &&
            fight.hands.has { it.isOf(Items.FISHING_ROD) } && fight.hasLineOfSight(target)
    }

    override fun begin(fight: BuiltInFight) {
        fight.hands.hold { it.isOf(Items.FISHING_ROD) }
        out = false
        phaseAt = fight.tick
        startHurtTime = fight.target?.hurtTime ?: 0
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (!fight.hands.mainHand.isOf(Items.FISHING_ROD)) return false
        if (fight.horizontalDistance() <= fight.swingReach() + ABORT_MARGIN) return false
        val elapsed = fight.tick - phaseAt
        return if (!out) tickCast(fight, target, elapsed) else tickHook(fight, target, elapsed)
    }

    private fun tickCast(fight: BuiltInFight, target: LivingEntity, elapsed: Long): Boolean {
        val rotation = Aiming.leadThrow(
            eye = fight.player.eyePosition, point = target.position().add(0.0, 1.0, 0.0),
            motion = fight.targetMotion(), speed = SPEED, gravity = GRAVITY,
        )
        fight.lookAt(rotation, BuiltInFight.FLICK)
        if (!fight.aimed(rotation, 4.5) && elapsed < 4) return true
        if (!fight.hands.use()) return false
        out = true
        phaseAt = fight.tick
        return true
    }

    private fun tickHook(fight: BuiltInFight, target: LivingEntity, elapsed: Long): Boolean {
        val hook = fight.player.fishing ?: return elapsed < 2
        val caught = hook.hookedIn === target ||
            target.hurtTime > startHurtTime ||
            Aiming.nearestPoint(target, hook.position()).distanceToSqr(hook.position()) < 0.36
        if (caught || hook.onGround() || elapsed >= 8) {
            if (caught && fight.cpsMode) comboUntil = fight.tick + 36L
            if (!fight.cpsMode || !caught) fight.hands.use()
            return false
        }
        return true
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    private companion object {
        const val MIN_RANGE = 4.4
        const val MODERN_MIN_RANGE = 5.8
        const val MAX_RANGE = 8.5
        const val CPS_MAX_RANGE = 7.4
        const val ABORT_MARGIN = 0.6

        /**
         * A cast hook flies at about 1.1 blocks a tick, falling 0.03 a tick.
         */
        const val SPEED = 1.1
        const val GRAVITY = 0.03
    }
}

/**
 * Snowballs, eggs and wind charges thrown at a target out of reach: knocks it back, off its pillar or into a hole,
 * without resetting modern melee weapon charge inside close sword range unless a knock-off is available.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Throw : Technique(Skill.THROW, 25, 15) {

    private var since = 0L
    private var aim = 0

    /** @agent gemini-4-neon */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        if (target.hurtTime > 2) return false
        val slot = fight.hands.find(Ranged::throwable) ?: return false
        val stack = fight.hands.stack(slot)
        val distance = fight.horizontalDistance()
        val max = if (stack.isOf(Items.WIND_CHARGE)) WIND_RANGE else MAX_RANGE
        val knockOff = fight.rules.guardsEdges &&
            EdgeGuard.canKnockOffTarget(fight.body.level, fight.player.position(), target.position())
        val min = if (fight.cpsMode || knockOff || stack.isOf(Items.WIND_CHARGE)) MIN_RANGE else MODERN_MIN_RANGE
        return distance in min..max && fight.hasLineOfSight(target)
    }

    override fun begin(fight: BuiltInFight) {
        fight.hands.hold(Ranged::throwable)
        since = fight.tick
        aim = fight.slow(2, 10)
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (!Ranged.throwable(fight.hands.mainHand) ||
            fight.horizontalDistance() <= fight.swingReach() + ABORT_MARGIN
        ) {
            return false
        }
        val gravity = if (fight.hands.mainHand.isOf(Items.WIND_CHARGE)) WIND_GRAVITY else GRAVITY
        val rotation = Aiming.leadThrow(
            eye = fight.player.eyePosition, point = target.position().add(0.0, 1.0, 0.0),
            motion = fight.targetMotion(), speed = SPEED, gravity = gravity,
        )
        fight.lookAt(rotation, BuiltInFight.FLICK)
        val aiming = fight.tick - since < aim && !fight.aimed(rotation, 3.0)
        if (!aiming) fight.hands.use()
        return aiming
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    private companion object {
        const val MIN_RANGE = 4.4
        const val MODERN_MIN_RANGE = 7.2
        const val ABORT_MARGIN = 0.55
        const val MAX_RANGE = 24.0
        const val WIND_RANGE = 12.0
        const val SPEED = 1.5
        const val GRAVITY = 0.03
        const val WIND_GRAVITY = 0.001
    }
}

/**
 * Far away: a pearl onto the target, thrown once the sent rotation brings the fighter down on the target's ground.
 *
 * @agent claude-opus-5-5
 */
internal class Pearl : Technique(Skill.PEARL, 20, 200) {

    private var since = 0L

    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        return fight.horizontalDistance() in MIN_RANGE..MAX_RANGE && fight.player.onGround() &&
            fight.hands.has { it.isOf(Items.ENDER_PEARL) } &&
            !fight.player.cooldowns.isOnCooldown(Items.ENDER_PEARL) &&
            fight.hasLineOfSight(target)
    }

    override fun begin(fight: BuiltInFight) {
        fight.hands.hold { it.isOf(Items.ENDER_PEARL) }
        since = fight.tick
    }

    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        val level = fight.body.level
        val players = fight.body.players()
        val rotation = Throws.pearlRotation(level, fight.player, target.position(), players) ?: return false
        fight.lookAt(rotation, 3.0)
        if (!Throws.pearlLandsAt(level, fight.player, fight.body.sentRotation, target.position(), players)) {
            return fight.tick - since <= AIM_TICKS
        }
        if (fight.hands.mainHand.isOf(Items.ENDER_PEARL)) fight.hands.use()
        return false
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    private companion object {
        const val MIN_RANGE = 14.0
        const val MAX_RANGE = 45.0
        const val AIM_TICKS = 10
    }
}

/**
 * Low with a golden apple to eat and the target close: a pearl onto ground away from it, so the apple goes down out of
 * reach; the fight picks the target up again after.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class EscapePearl : Technique(Skill.PEARL, 85, 200) {

    private var rotation: ViewRotation? = null
    private var since = 0L
    private var searchAt = 0L

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        val player = fight.player
        if (player.health + player.absorptionAmount <= MIN_HP) return false
        val pearl = fight.hands.has { it.isOf(Items.ENDER_PEARL) }
        if (!wants(fight.health(), fight.distance(), pearl, fight.hands.has { it.isGoldenApple })) return false
        if (!player.onGround() || player.cooldowns.isOnCooldown(Items.ENDER_PEARL)) return false
        if (fight.tick < searchAt) return false
        rotation = Throws.pearlAway(fight.body.level, player, target.position(), MIN_AWAY, fight.body.players())
        if (rotation == null) searchAt = fight.tick + SEARCH_TICKS
        return rotation != null
    }

    override fun begin(fight: BuiltInFight) {
        fight.hands.hold { it.isOf(Items.ENDER_PEARL) }
        since = fight.tick
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        fight.moveControlled = true
        val rotation = rotation ?: return false
        fight.lookAt(rotation, 3.0)
        val players = fight.body.players()
        val lands = Throws.pearlLands(fight.body.level, fight.player, fight.body.sentRotation, players)
        if (!fight.aimed(rotation, 3.0) || !lands) return fight.tick - since <= AIM_TICKS
        if (fight.hands.mainHand.isOf(Items.ENDER_PEARL)) fight.hands.use()
        return false
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    companion object {
        const val MIN_HP = 6f
        const val LOW = 0.35
        const val CLOSE = 6.0
        const val MIN_AWAY = 10.0
        const val AIM_TICKS = 10
        const val SEARCH_TICKS = 20

        /**
         * Whether a fighter at [health] (share of max) with [distance] to its target escapes by pearl.
         */
        fun wants(health: Double, distance: Double, hasPearl: Boolean, hasApple: Boolean): Boolean =
            hasPearl && hasApple && health < LOW && distance <= CLOSE
    }
}
