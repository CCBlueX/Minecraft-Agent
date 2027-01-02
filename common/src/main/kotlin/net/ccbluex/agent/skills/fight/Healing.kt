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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.skills.isGoldenApple
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffects

/**
 * Eats a golden apple when low, backing off; walls itself in first when it carries blocks and the target is close. A
 * fighter with totems also eats right after a pop, and whenever its absorption is gone and the target is not close.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Gapple : Technique(Skill.GAPPLE, 70, 60) {

    private var walls = 0
    private var since = 0L

    override val heals: Boolean
        get() = true

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun can(fight: BuiltInFight): Boolean {
        if (fight.eatWanted || fight.body.isUsingItem || !fight.hands.has { it.isGoldenApple }) return false
        val target = fight.target
        val finishNow = target != null && Striking.life(target) <= 6.0 && fight.distance() < 9.0 &&
            (fight.hands.offHand.protectsFromDeath || fight.player.health > 6f)
        if (finishNow) return false
        val popped = fight.carriesTotems() && fight.tick - fight.poppedAt <= POP_TICKS
        val flankerNear = hasCloseFlanker(fight)
        if (!canStartEatingSafely(fight, popped, flankerNear)) return false
        val effective = Striking.life(fight.player) / fight.player.maxHealth.coerceAtLeast(1f)
        if (effective < LOW * fight.style.heal && fight.player.absorptionAmount <= 0f || effective < CRITICAL_LOW) {
            return true
        }
        return fight.carriesTotems() && (popped || fight.player.absorptionAmount <= 0 &&
            !flankerNear && isTargetClear(fight, ABSORB_SAFE_DISTANCE))
    }

    private fun hasCloseFlanker(fight: BuiltInFight): Boolean =
        fight.flankers.any { fight.reachDistance(it) < SAFE_DISTANCE && fight.hasLineOfSight(it) }

    private fun isTargetClear(fight: BuiltInFight, minDistance: Double): Boolean {
        val target = fight.target ?: return true
        return fight.distance() >= minDistance || !fight.hasLineOfSight(target)
    }

    private fun canStartEatingSafely(fight: BuiltInFight, popped: Boolean, flankerNear: Boolean): Boolean {
        if (flankerNear) return false
        if (isTargetClear(fight, SAFE_DISTANCE)) return true
        val canWall = fight.hands.has { it.isBuildingBlock }
        return popped && (canWall || isTargetClear(fight, POP_SAFE_DISTANCE))
    }

    override fun begin(fight: BuiltInFight) {
        walls = if (fight.hands.has { it.isBuildingBlock } && fight.distance() < WALL_DISTANCE) 2 else 0
        since = fight.tick
        if (walls == 0) startEating(fight)
    }

    private fun startEating(fight: BuiltInFight) {
        if (fight.hands.hold { it.isGoldenApple }) fight.body.startUsingItem(InteractionHand.MAIN_HAND)
        since = fight.tick
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.attackHeld = true
        fight.moveControlled = true
        if (walls > 0) return tickWall(fight)
        fight.backOff()
        val elapsed = fight.tick - since
        if (isRushedWhileEating(fight, elapsed)) return false
        if (!fight.body.isUsingItem && elapsed > 3) return false
        return elapsed < fight.hands.mainHand.consumeTicks + 8
    }

    private fun tickWall(fight: BuiltInFight): Boolean {
        val target = fight.target
        val built = if (target == null) false else Building.wall(fight, target.position(), 2 - walls)
        val timedOut = fight.tick - since >= WALL_TICKS
        if (timedOut || built != null && (!built || --walls == 0)) {
            walls = 0
            startEating(fight)
        }
        return true
    }

    private fun isRushedWhileEating(fight: BuiltInFight, elapsed: Long): Boolean {
        val target = fight.target ?: return false
        if (!fight.hasLineOfSight(target)) return false
        val dist = fight.distance()
        val critical = fight.player.health <= 4f && elapsed >= 14
        return fight.player.health >= ABORT_HP && dist < ABORT_DISTANCE ||
            !critical && dist < URGENT_ABORT_DISTANCE && elapsed < EAT_FINISH_COMMIT
    }

    override fun end(fight: BuiltInFight) {
        fight.body.releaseUsingItem()
        fight.hands.holdPrimary()
    }

    private companion object {
        const val LOW = 0.4
        const val CRITICAL_LOW = 0.25
        const val POP_TICKS = 20
        const val SAFE_DISTANCE = 6.0
        const val POP_SAFE_DISTANCE = 5.0
        const val ABSORB_SAFE_DISTANCE = 11.0
        const val ABORT_HP = 14f
        const val ABORT_DISTANCE = 4.2
        const val URGENT_ABORT_DISTANCE = 3.2
        const val EAT_FINISH_COMMIT = 22
        const val WALL_DISTANCE = 4.0
        const val WALL_TICKS = 10
    }
}

/**
 * Throws a splash potion at its own feet: it leaves the hand 20 degrees above the look, so the fighter looks down
 * 80 to 90 degrees for it to land within a block.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal abstract class Splash(kind: Skill, priority: Int, cooldown: Int) : Technique(kind, priority, cooldown) {

    private var effect: MobEffect? = null
    private var xRot = 85f
    private var since = 0L

    abstract fun potion(fight: BuiltInFight): MobEffect?

    open fun targetRotation(fight: BuiltInFight): ViewRotation = ViewRotation(fight.yRot, xRot)

    override fun begin(fight: BuiltInFight) {
        if (fight.body.isUsingItem) fight.body.releaseUsingItem()
        effect = potion(fight)
        xRot = fight.random.nextDouble(80.0, 90.0).toFloat()
        since = fight.tick
    }

    fun lookDown(fight: BuiltInFight) {
        fight.attackHeld = true
        fight.lookAt(targetRotation(fight), 4.0)
    }

    /**
     * Looks down and throws once aimed, or after 6 ticks whatever the aim; true once there is nothing to throw.
     *
     * @agent gemini-4-neon
     */
    fun aimAndThrow(fight: BuiltInFight): Boolean {
        val rotation = targetRotation(fight)
        fight.attackHeld = true
        fight.lookAt(rotation, 4.0)
        val splash = effect ?: return true
        if (!fight.aimed(rotation, AIM_TOLERANCE) && fight.tick - since < AIM_TICKS) {
            return false
        }
        if (fight.hands.hold { it.splashes(splash) }) fight.hands.use()
        effect = null
        return true
    }

    fun next(fight: BuiltInFight) {
        effect = potion(fight)
        since = fight.tick
    }

    override fun end(fight: BuiltInFight) = fight.hands.holdPrimary()

    private companion object {
        const val AIM_TOLERANCE = 6.0
        const val AIM_TICKS = 6
    }
}

/**
 * Under half health (or slightly earlier while stocked): sprints away from the opponent and throws a splash potion
 * down-forward into its own path so the fighter gets the full heal without healing the opponent; falls back to
 * straight down when cornered against a wall or void edge.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class PotHeal : Splash(Skill.POT_HEAL, 75, 10) {

    private var strafe = 1f
    private var thrown = 0
    private var queuedSecond = false
    private var secondAt = 0L
    private var runAwayDir: Vec3? = null

    override val heals: Boolean
        get() = true

    override fun potion(fight: BuiltInFight): MobEffect? =
        MobEffects.INSTANT_HEALTH.takeIf { effect -> fight.hands.has { it.splashes(effect) } }

    private fun healCount(fight: BuiltInFight): Int =
        (0 until Inventory.INVENTORY_SIZE).sumOf { slot ->
            val stack = fight.hands.stack(slot)
            if (stack.splashes(MobEffects.INSTANT_HEALTH)) stack.count else 0
        }

    private fun lowThreshold(fight: BuiltInFight): Double =
        if (healCount(fight) >= STOCKED_POTS) LOW_STOCKED else LOW

    private fun safeRunAway(fight: BuiltInFight): Vec3? {
        val target = fight.target ?: return null
        val here = fight.player.position()
        val away = Vec3(here.x - target.x, 0.0, here.z - target.z)
        if (away.lengthSqr() < 0.04) return null
        val unit = away.normalize()
        val level = fight.body.level
        if (fight.rules.guardsEdges && !EdgeGuard.hasFloorAlong(level, here, unit, 3.5)) return null
        val blocked = (1..2).any { step ->
            val feet = BlockPos.containing(here.add(unit.scale(step.toDouble())))
            EdgeGuard.isSolid(level, feet) && EdgeGuard.isSolid(level, feet.above())
        }
        return unit.takeUnless { blocked }
    }

    override fun targetRotation(fight: BuiltInFight): ViewRotation {
        val away = runAwayDir
        return if (away != null) ViewRotation(away.yRot, FORWARD_DOWN_X_ROT) else ViewRotation(fight.yRot, DOWN_X_ROT)
    }

    override fun can(fight: BuiltInFight): Boolean =
        !fight.eatWanted && fight.low(lowThreshold(fight)) && potion(fight) != null

    override fun begin(fight: BuiltInFight) {
        super.begin(fight)
        strafe = if (fight.random.nextBoolean()) 1f else -1f
        thrown = 0
        queuedSecond = false
        runAwayDir = safeRunAway(fight)
    }

    /** @agent gemini-4-neon */
    override fun tick(fight: BuiltInFight): Boolean {
        fight.moveControlled = true
        runAwayDir = safeRunAway(fight)
        val away = runAwayDir
        if (away != null) {
            fight.footwork.stepTowardsDirection(away)
        } else {
            fight.backOff()
            if (fight.style.strafe > 0) fight.strafe = strafe
        }
        if (!fight.low(lowThreshold(fight)) || potion(fight) == null) return false
        if (thrown == 1) return tickSecond(fight)
        if (aimAndThrow(fight)) {
            thrown++
            if (potion(fight) == null) return false
            secondAt = fight.tick + fight.random.nextInt(2, 5)
        }
        return true
    }

    private fun tickSecond(fight: BuiltInFight): Boolean {
        if (fight.tick < secondAt) {
            lookDown(fight)
            return true
        }
        if (!queuedSecond) {
            next(fight)
            queuedSecond = true
        }
        return !aimAndThrow(fight)
    }

    private companion object {
        const val LOW = 0.5
        const val LOW_STOCKED = 0.56
        const val STOCKED_POTS = 3
        const val DOWN_X_ROT = 89f
        const val FORWARD_DOWN_X_ROT = 83f
    }
}

/**
 * Splashes strength or swiftness again when it is missing or has under 5 seconds left, outside splash range of the
 * opponent so buffs are not shared.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class PotBuff : Splash(Skill.POT_BUFF, 60, 10) {

    override fun potion(fight: BuiltInFight): MobEffect? =
        listOf(MobEffects.STRENGTH, MobEffects.SPEED).firstOrNull { effect ->
            (fight.player.getEffect(effect)?.duration ?: 0) < RENEW_TICKS && fight.hands.has { it.splashes(effect) }
        }

    /** @agent gemini-4-neon */
    override fun can(fight: BuiltInFight): Boolean = potion(fight) != null && fight.distance() > BUFF_SAFE_RANGE

    override fun tick(fight: BuiltInFight): Boolean = !aimAndThrow(fight)

    private companion object {
        const val RENEW_TICKS = 100
        const val BUFF_SAFE_RANGE = 4.5
    }
}
