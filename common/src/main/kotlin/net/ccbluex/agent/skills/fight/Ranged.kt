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

import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * Bow, rod and throwables: everything the fighter shoots or throws at its target.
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
 * Draws the bow on a target out of melee range and shoots where it will be.
 *
 * @agent claude-opus-5-5
 */
internal class Bow : Technique(Skill.BOW, 20, 30) {

    private var since = 0L
    private var draw = 0
    private var shot = false

    /** @agent claude-opus-5-6 */
    override fun can(fight: BuiltInFight): Boolean {
        val target = fight.target ?: return false
        val distance = fight.horizontalDistance()
        if (fight.cpsMode && distance < 15.0 && fight.canFinish(target)) return false
        return distance in MIN_RANGE..MAX_RANGE && fight.hasLineOfSight(target) && Ranged.bowLoaded(fight)
    }

    override fun begin(fight: BuiltInFight) {
        shot = false
        if (fight.hands.hold { it.isOf(Items.BOW) }) fight.body.startUsingItem(InteractionHand.MAIN_HAND)
        since = fight.tick
        draw = fight.slow(20, 40)
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        val distance = fight.horizontalDistance()
        val flankerClose = fight.flankers.any {
            Aiming.horizontal(fight.player.position(), it.position()) < ABORT_RANGE
        }
        val elapsed = fight.tick - since
        val speed = bowSpeed(elapsed)
        val rotation = Aiming.leadThrow(
            eye = fight.player.eyePosition, point = target.position().add(0.0, AIM_HEIGHT, 0.0),
            motion = fight.targetMotion(), speed = speed, gravity = SimulatedArrow.GRAVITY, drag = SimulatedArrow.DRAG,
        )
        fight.lookAt(rotation, BuiltInFight.FLICK)
        if (distance < ABORT_RANGE || flankerClose) {
            if (elapsed >= 10 && fight.aimed(rotation, 9.0)) {
                fight.body.releaseUsingItem()
                shot = true
            }
            return false
        }
        if (!fight.cpsMode && fight.skillLevel.technique >= 0.5 && distance < 8.5 && safeBack(fight)) {
            fight.moveControlled = true
            fight.forward = -1f
        }
        if (elapsed < draw || !fight.aimed(rotation, 3.5) && elapsed < draw + 6) return true
        fight.body.releaseUsingItem()
        shot = true
        return false
    }

    private fun bowSpeed(elapsed: Long): Double {
        val t = (elapsed.coerceAtMost(20L) / 20.0)
        val power = ((t * t + t * 2.0) / 3.0).coerceIn(0.3, 1.0)
        return SPEED * power
    }

    private fun safeBack(fight: BuiltInFight): Boolean = !fight.rules.guardsEdges ||
        EdgeGuard.hasFloorAlong(
            fight.body.level, fight.player.position(), Footwork.heading(fight.yRot.toDouble()).scale(-1.0), 4.5,
        )

    override fun end(fight: BuiltInFight) {
        fight.hands.holdPrimary()
        if (!shot && fight.body.isUsingItem && fight.hands.mainHand.isOf(Items.BOW)) fight.body.releaseUsingItem()
    }

    private companion object {
        const val MIN_RANGE = 9.0
        const val MAX_RANGE = 45.0
        const val ABORT_RANGE = 5.0
        const val AIM_HEIGHT = 1.2

        /**
         * A fully drawn arrow, blocks a tick.
         */
        const val SPEED = 3.0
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
        val maxRange = if (fight.cpsMode) 7.4 else MAX_RANGE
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

    /** @agent claude-opus-5-6 */
    private fun tickCast(fight: BuiltInFight, target: LivingEntity, elapsed: Long): Boolean {
        val rotation = Aiming.leadThrow(
            eye = fight.player.eyePosition, point = target.position().add(0.0, 1.0, 0.0),
            motion = fight.targetMotion(), speed = fight.mechanics.hookSpeed,
            gravity = fight.mechanics.hookGravity, drag = fight.mechanics.hookDrag,
        )
        fight.lookAt(rotation, BuiltInFight.FLICK)
        if (!fight.aimed(rotation, 4.5) && elapsed < 4) return true
        if (!fight.hands.use()) return false
        out = true
        phaseAt = fight.tick
        return true
    }

    /** @agent claude-opus-5-6 */
    private fun tickHook(fight: BuiltInFight, target: LivingEntity, elapsed: Long): Boolean {
        val hook = fight.player.fishing ?: return elapsed < 2
        val caught = hook.hookedIn === target ||
            target.hurtTime > startHurtTime ||
            Aiming.nearestPoint(target, hook.position()).distanceToSqr(hook.position()) < 0.36
        if (caught || hook.onGround() || elapsed >= if (fight.mechanics == Mechanics.V1_8) 8 else 15) {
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
        const val ABORT_MARGIN = 0.6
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

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (!Ranged.throwable(fight.hands.mainHand) ||
            fight.horizontalDistance() <= fight.swingReach() + ABORT_MARGIN
        ) {
            return false
        }
        val isWindCharge = fight.hands.mainHand.isOf(Items.WIND_CHARGE)
        val rotation = Aiming.leadThrow(
            eye = fight.player.eyePosition, point = target.position().add(0.0, 1.0, 0.0),
            motion = fight.targetMotion(), speed = Throws.SPEED,
            gravity = if (isWindCharge) WIND_GRAVITY else Throws.GRAVITY,
            drag = if (isWindCharge) 1.0 else Throws.DRAG,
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
        const val WIND_GRAVITY = 0.001
    }
}
