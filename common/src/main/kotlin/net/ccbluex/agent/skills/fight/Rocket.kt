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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.gliderSlot
import net.ccbluex.agent.world.entity.positionAt
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

/**
 * An elytra flight on fireworks: a jump that opens the elytra, a rocket up and over the target, then the elytra taken
 * off for a free-fall mace dive onto it. With a spear, passes through the target at its height with the charge held
 * out, which hurts by the flight speed. Starts on the ground 4 to 40 blocks away with an elytra worn and fireworks.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Rocket : Technique(Skill.ROCKET, 50, 80) {

    private enum class Phase { TAKEOFF, BOOST, CRUISE, PASS, DIVE }

    private var phase = Phase.TAKEOFF
    private var since = 0L
    private var phaseAt = 0L
    private var boostUntil = 0L
    private var passing = false
    private var passes = 0

    /**
     * The hotbar slot the elytra went to for the dive; null while it is worn.
     */
    private var stowed: Int? = null

    /** @agent claude-opus-5-6 */
    override fun can(fight: BuiltInFight): Boolean {
        if (!fight.player.onGround() || fight.horizontalDistance() !in MIN_RANGE..MAX_RANGE) return false
        return fight.player.gliderSlot() != null && hasFirework(fight) &&
            (canDive(fight) || fight.hands.has { it.isSpear })
    }

    private fun hasFirework(fight: BuiltInFight): Boolean =
        fight.hands.offHand.isOf(Items.FIREWORK_ROCKET) || fight.hands.has { it.isOf(Items.FIREWORK_ROCKET) }

    /**
     * A rocket from the off hand, else from the inventory into the main hand; boosts while it burns.
     */
    private fun fire(fight: BuiltInFight): Boolean {
        val offHand = fight.hands.offHand.isOf(Items.FIREWORK_ROCKET)
        if (!offHand && !fight.hands.hold { it.isOf(Items.FIREWORK_ROCKET) }) return false
        val hand = if (offHand) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        val flight = fight.player.getItemInHand(hand).fireworkFlightDuration ?: 0
        if (!fight.body.useItem(hand)) return false
        boostUntil = fight.tick + BOOST_TICKS * (1 + flight)
        return true
    }

    private fun boosting(fight: BuiltInFight): Boolean = fight.tick < boostUntil

    private fun canDive(fight: BuiltInFight): Boolean =
        fight.hands.has { it.isOf(Items.MACE) } && diveSlot(fight.hands::stack) != null

    private fun phase(fight: BuiltInFight, phase: Phase) {
        this.phase = phase
        phaseAt = fight.tick
    }

    override fun begin(fight: BuiltInFight) {
        since = fight.tick
        boostUntil = 0
        passes = 0
        stowed = null
        passing = fight.hands.has { it.isSpear } && (!fight.hands.has { it.isOf(Items.MACE) } ||
            fight.random.nextDouble() < minOf(1.0, fight.skillLevel.technique))
        phase(fight, Phase.TAKEOFF)
        fight.moveControlled = true
        fight.attackHeld = true
        fight.jump = true
        fight.forward = 1f
        fight.sprint = true
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.moveControlled = true
        fight.attackHeld = true
        val target = fight.target ?: return false
        if (fight.tick - since > MAX_TICKS) return false
        val player = fight.player
        val elapsed = fight.tick - phaseAt
        val flying = player.isFallFlying && !player.onGround()
        val towards = Aiming.rotation(player.eyePosition, target.position()).yRot
        return when (phase) {
            Phase.TAKEOFF -> tickTakeoff(fight, flying, elapsed, towards)
            Phase.BOOST, Phase.CRUISE -> tickFlight(fight, target, flying, elapsed, towards)
            Phase.PASS -> tickPass(fight, target, flying, elapsed)
            Phase.DIVE -> tickDive(fight, target)
        }
    }

    private fun tickTakeoff(fight: BuiltInFight, flying: Boolean, elapsed: Long, towards: Float): Boolean {
        fight.forward = 1f
        fight.sprint = true
        fight.lookAt(ViewRotation(towards, CLIMB_X_ROT), 3.0)
        if (flying) {
            if (!fire(fight)) return false
            phase(fight, Phase.BOOST)
            return true
        }
        if (elapsed > TAKEOFF_TICKS) return false
        fight.jump = if (fight.player.onGround()) true else elapsed % 2 == 0L
        return true
    }

    /** @agent claude-opus-5-6 */
    private fun tickFlight(
        fight: BuiltInFight,
        target: LivingEntity,
        flying: Boolean,
        elapsed: Long,
        towards: Float,
    ): Boolean {
        if (!flying) return elapsed <= 5
        val player = fight.player
        val height = player.y - target.y
        val spear = passing && passes < MAX_PASSES && fight.hands.has { it.isSpear }
        if (phase == Phase.CRUISE) {
            val switched = tryCruiseSwitch(fight, target, height, spear)
            if (switched != null) return switched
        }
        val eye = player.eyePosition
        val chest = target.positionAt(1 / 1.8)
        val xRot = if (phase == Phase.CRUISE && spear) {
            Aiming.rotation(eye, chest).xRot.coerceIn(-PASS_X_ROT, PASS_X_ROT)
        } else if (phase == Phase.BOOST || height < CLIMB_HEIGHT) {
            CLIMB_X_ROT
        } else {
            LEVEL_X_ROT
        }
        fight.lookAt(ViewRotation(towards, xRot), 3.0)
        if (!boosting(fight)) {
            if (phase == Phase.BOOST) phase(fight, Phase.CRUISE) else if (height < REFUEL_HEIGHT) fireIfHeld(fight)
        }
        return true
    }

    private fun tryCruiseSwitch(fight: BuiltInFight, target: LivingEntity, height: Double, spear: Boolean): Boolean? {
        val mace = canDive(fight)
        if (!spear && !mace) return false
        val distance = fight.horizontalDistance()
        if (spear && abs(height) < PASS_HEIGHT && distance in PASS_MIN..PASS_MAX) {
            if (!boosting(fight)) fireIfHeld(fight)
            fight.hands.hold { it.isSpear }
            fight.body.startUsingItem(InteractionHand.MAIN_HAND)
            phase(fight, Phase.PASS)
            return true
        }
        if (mace && divesOnto(fight.player.position(), fight.player.deltaMovement, target.position())) {
            dive(fight)
            return true
        }
        return null
    }

    private fun fireIfHeld(fight: BuiltInFight) {
        if (hasFirework(fight)) fire(fight)
    }

    /** @agent claude-opus-5-6 */
    private fun tickPass(fight: BuiltInFight, target: LivingEntity, flying: Boolean, elapsed: Long): Boolean {
        if (!flying) return elapsed <= 5
        if (!fight.hands.hold { it.isSpear }) return false
        if (!fight.body.isUsingItem) fight.body.startUsingItem(InteractionHand.MAIN_HAND)
        val player = fight.player
        fight.lookAt(Aiming.rotation(player.eyePosition, target.positionAt(1 / 1.8)), 4.0)
        if (!boosting(fight) && fight.hands.offHand.isOf(Items.FIREWORK_ROCKET)) fire(fight)
        val ahead = target.position().subtract(player.position()).multiply(1.0, 0.0, 1.0)
        val past = ahead.dot(player.deltaMovement.multiply(1.0, 0.0, 1.0)) <= 0 && ahead.length() < PAST_RANGE
        if (past || elapsed > PASS_TICKS) {
            fight.releaseItem()
            fight.hands.holdPrimary()
            passes++
            phase(fight, Phase.CRUISE)
        }
        return true
    }

    private fun tickDive(fight: BuiltInFight, target: LivingEntity): Boolean {
        val player = fight.player
        if (!fight.hands.hold { it.isOf(Items.MACE) } || player.onGround()) return false
        fight.forward = 1f
        val next = player.eyePosition.add(player.deltaMovement)
        fight.lookAt(Aiming.rotation(next, Aiming.nearestPoint(target, next)), 4.0)
        if (player.fallDistance > SMASH_FALL && fight.inReach(target) && fight.aimedAt(target)) {
            fight.strike(target)
            return false
        }
        return true
    }

    /** @agent claude-opus-5-6 */
    private fun dive(fight: BuiltInFight) {
        val (slot, spare) = diveSlot(fight.hands::stack) ?: return
        val worn = fight.player.gliderSlot() ?: return
        spare?.let { fight.body.swapWithHotbar(it, slot) }
        fight.body.swapWithHotbar(GearScore.wornIndex(worn), slot)
        stowed = slot
        fight.hands.hold { it.isOf(Items.MACE) }
        phase(fight, Phase.DIVE)
    }

    /** @agent claude-opus-5-6 */
    override fun end(fight: BuiltInFight) {
        fight.releaseItem()
        stowed?.let { slot ->
            val glider = fight.hands.stack(slot).takeIf { it.isGlider }?.equipmentSlot ?: return@let
            if (fight.player.getItemBySlot(glider).isEmpty) {
                fight.body.swapWithHotbar(GearScore.wornIndex(glider), slot)
            }
        }
        stowed = null
        fight.hands.holdPrimary()
    }

    private companion object {
        const val MIN_RANGE = 4.0
        const val MAX_RANGE = 40.0
        const val MAX_TICKS = 240
        const val TAKEOFF_TICKS = 8
        const val MAX_PASSES = 3

        /**
         * Ticks a rocket burns per point of flight duration, plus one.
         */
        const val BOOST_TICKS = 10
        const val CLIMB_X_ROT = -35f
        const val LEVEL_X_ROT = 5f
        const val PASS_X_ROT = 25f
        const val CLIMB_HEIGHT = 12.0
        const val REFUEL_HEIGHT = 8.0
        const val PASS_HEIGHT = 4.0
        const val PASS_MIN = 12.0
        const val PASS_MAX = 24.0
        const val PASS_TICKS = 40
        const val PAST_RANGE = 6.0
        const val SMASH_FALL = 1.5
    }
}

/**
 * The hotbar slot the elytra goes to for a dive, never the one the hands swap items through nor the mace's, and the
 * empty slot in the rest of the inventory its stack moves to first when the hotbar is full (null when the hotbar slot
 * is empty already). Null when the whole inventory is full.
 *
 * @agent claude-opus-5-5
 */
internal fun diveSlot(stack: (Int) -> ItemStack): Pair<Int, Int?>? {
    val hotbar = 0 until Hands.SCRATCH_SLOT
    hotbar.firstOrNull { stack(it).isEmpty }?.let { return it to null }
    val spare = (Inventory.SELECTION_SIZE until Inventory.INVENTORY_SIZE)
        .firstOrNull { stack(it).isEmpty } ?: return null
    val slot = hotbar.firstOrNull { !stack(it).isOf(Items.MACE) } ?: return null
    return slot to spare
}

/**
 * Whether a glider at [position] moving at [velocity] that takes its elytra off now comes down on [target]: high
 * enough above it, and carried by its speed to within a hit of it while air drag takes 9% of that speed a tick.
 *
 * @agent claude-opus-5-5
 */
internal fun divesOnto(position: Vec3, velocity: Vec3, target: Vec3): Boolean {
    if (position.y - target.y <= DIVE_HEIGHT) return false
    val landingX = position.x + velocity.x * DRIFT_TICKS
    val landingZ = position.z + velocity.z * DRIFT_TICKS
    val dx = landingX - target.x
    val dz = landingZ - target.z
    return dx * dx + dz * dz < DIVE_AIM * DIVE_AIM
}

private const val DIVE_HEIGHT = 6.0
private const val DIVE_AIM = 3.0

private val DRIFT_TICKS: Double =
    LivingEntity.BASE_HORIZONTAL_AIR_DRAG / (1.0 - LivingEntity.BASE_HORIZONTAL_AIR_DRAG)
