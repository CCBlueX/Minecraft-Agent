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
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.FightingStyle
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Items
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * How the fighter moves around its target: each tick the keys [Tactics.moves] score highest, with the w-tap, jumps,
 * the hit reactions and sword block-hits.
 * Far away it leaves the walk to the navigator ([chasing]), across a void gap only when it does not guard edges.
 *
 * From LiquidBounce: [Outnumbered.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/Outnumbered.kt#L60-L60)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Footwork(private val fight: BuiltInFight) {

    private var strafeDir = 1
    private var strafing = true
    private var strafeSwitchAt = 0L
    private var wtapTicks = 0
    private var stap = false
    private var feintUntil = 0L
    private var feintAt = 0L
    private var blockHitUntil = 0L
    private var resetJump = false
    private var explained = ""
    private var explainAt = 0L

    /**
     * Whether the target is far, or across a gap and edges are not guarded, so the navigator walks there.
     */
    var chasing = false
        private set

    /**
     * Whether a sprint hit from the target would knock the fighter into the void this tick: it heads inland and skips
     * crit jumps.
     */
    var isCornered = false
        private set

    private val player get() = fight.player
    private val level get() = fight.body.level

    fun startTick() { resetJump = false; chasing = false; isCornered = false }

    fun stop() { wtapTicks = 0; releaseBlockHit() }

    /** @agent gemini-4-neon */
    fun releaseBlockHit() {
        if (blockHitUntil == 0L) return
        blockHitUntil = 0L; fight.body.releaseUsingItem()
    }

    /** @agent gemini-4-neon */
    fun clearBlockHit() { blockHitUntil = 0L }

    /** @agent gemini-4-neon */
    fun startWtap() {
        val ring = fight.rules.ringCentre != null
        wtapTicks = if (fight.cpsMode) fight.random.nextInt(2, 4) else if (ring) 1 else fight.random.nextInt(1, 3)
        stap = !ring && fight.random.nextDouble() < 0.3
    }

    /**
     * A jump the tick a hit lands takes the edge off its knockback, and the return hit comes at once when the charge
     * allows a sprint hit. A style that hits back does so under any rules.
     */
    fun reactToHit() {
        val tick = fight.tick
        if (fight.style.hitBack) {
            fight.striking.hitBackUntil = tick + HIT_BACK_TICKS
            if (fight.cpsMode) fight.striking.clickNow()
        }
        if (!fight.rules.hitReactions) return
        val chance = minOf(1.0, fight.skillLevel.technique * 0.8)
        resetJump = player.onGround() && fight.random.nextDouble() < chance
        if (fight.random.nextDouble() < chance) fight.striking.hitBackUntil = tick + HIT_BACK_TICKS
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun move(agent: Agent, target: LivingEntity) {
        val here = player.position()
        val distance = Aiming.horizontal(here, target.position())
        isCornered = fight.rules.guardsEdges && (fight.flankers + target).any {
            Aiming.horizontal(here, it.position()) <= CORNER_RANGE &&
                EdgeGuard.canKnockOffTarget(level, it.position(), here)
        }
        if (shouldChase(here, target, distance)) {
            chasing = true
            return
        }
        if (fight.style == FightingStyle.TRICKSTER) feint(fight.reachDistance(target))
        val situation = situation(here, target)
        val chasers = Chasers(fight, situation.opponents, situation::hasGround, situation::isWall)
        if (fight.tick >= strafeSwitchAt) switchStrafe(here, situation, chasers)
        val moves = moves(here, situation, chasers, forwards())
        val best = moves.maxBy { fight.tactics.moves.of(it) }
        explain(agent, best, moves)
        fight.forward = best.forward.toFloat()
        fight.strafe = best.strafe.toFloat()
        fight.sprint = fight.forward > 0
        if (shouldStepJump(here, distance) || resetJump) fight.jump = true
        blockHit()
    }

    /** @agent claude-opus-5-6 */
    private fun shouldChase(here: Vec3, target: LivingEntity, distance: Double): Boolean {
        val isCrowded = fight.flankers.any { Aiming.horizontal(here, it.position()) <= CHASE_RANGE }
        val isAtRim = fight.rules.guardsEdges && EdgeGuard.nearestVoidDistance(level, here, RIM) < RIM
        if (!player.onGround() || isCrowded || isAtRim) return false
        val gap = distance > 2.5 && EdgeGuard.hasVoidGap(level, here, target.position())
        if (gap) return !fight.rules.guardsEdges
        return distance > maxOf(CHASE_RANGE, keep(target) + 2) || !fight.hasLineOfSight(target)
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun switchStrafe(here: Vec3, situation: Situation, chasers: Chasers) {
        strafing = false
        strafeDir = when (fight.rules.strafe) {
            Rules.Strafe.LEFT -> 1
            Rules.Strafe.RIGHT -> -1
            Rules.Strafe.FREE -> {
                val sides = moves(here, situation, chasers, 0..0)
                    .filter { it.strafe != 0 }
                    .associateWith { fight.tactics.moves.of(it) }
                val best = sides.maxBy { it.value }
                val isClear = best.value - sides.values.min() > CLEAR_SIDE
                if (isClear) best.key.strafe else if (fight.random.nextBoolean()) 1 else -1
            }
        }
        strafing = fight.random.nextDouble() < fight.skillLevel.strafe * fight.style.strafe
        strafeSwitchAt = fight.tick + fight.random.nextInt(10, 36)
    }

    /** @agent claude-opus-5-6 */
    private fun explain(agent: Agent, best: Move, moves: List<Move>) {
        if (fight.tick < explainAt) return
        explainAt = fight.tick + EXPLAIN_TICKS
        val reason = fight.tactics.moves.reason(best, moves)
        if (reason != explained) agent.decide("move", fight.tactics.moves.of(best), reason)
        explained = reason
    }

    /** @agent claude-opus-5-6 */
    private fun situation(here: Vec3, target: LivingEntity): Situation {
        val range = range(target)
        return Situation(
            level, fight.rules, target, fight.flankers, range, range < KEEP_CHARGING && !fight.striking.charging(),
            listOfNotNull(blastThreat(here, target)),
        )
    }

    /** @agent claude-opus-5-6 */
    private fun forwards(): IntRange {
        if (wtapTicks <= 0 || !player.onGround() || player.hurtTime > 0) return -1..1
        wtapTicks--
        return if (stap) -1..0 else 0..0
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun moves(here: Vec3, situation: Situation, chasers: Chasers, forwards: IntRange): List<Move> {
        val sides = when (fight.rules.strafe) {
            Rules.Strafe.LEFT -> 1..1
            Rules.Strafe.RIGHT -> -1..-1
            Rules.Strafe.FREE -> -1..1
        }
        return forwards.flatMap { forward -> sides.map { side -> move(here, situation, chasers, forward, side) } }
    }

    /** @agent claude-opus-5-6 */
    private fun move(here: Vec3, situation: Situation, chasers: Chasers, forward: Int, side: Int): Move {
        val ahead = heading(fight.yRot.toDouble())
        val keys = Vec3(ahead.x * forward + ahead.z * side, 0.0, ahead.z * forward - ahead.x * side)
        val way = if (keys.lengthSqr() < 1e-4) Vec3.ZERO else keys.normalize()
        val stride = if (!player.onGround()) AIR_STRIDE else if (forward > 0) SPRINT_STRIDE else WALK_STRIDE
        val coast = if (player.onGround()) Vec3.ZERO else player.deltaMovement.horizontal().scale(AIR_TICKS)
        val isWeaving = strafing && side == strafeDir && (player.onGround() || player.hurtTime == 0)
        val danger = chasers.danger(way, isSprinting = forward > 0)
        return Move(forward, side, here.add(coast).add(way.scale(stride)), isWeaving, situation, danger)
    }

    /** @agent claude-opus-5-6 */
    private fun range(target: LivingEntity): Double {
        val keep = keep(target)
        val waiting = !fight.cpsMode && fight.skillLevel.technique >= 0.5 && fight.rules.ringCentre == null &&
            (target.hurtTime > 2 || fight.striking.charging())
        return when {
            fight.minReach() > 0 -> fight.minReach() + 0.5
            fight.tick < feintUntil -> KEEP_CHARGING
            keep > 0 -> keep
            waiting -> fight.maxReach() + WAIT
            fight.flankers.isEmpty() -> PRESSING
            else -> fight.swingReach() - if (fight.rules.ringCentre != null) RING_CLOSE else CLOSE
        }
    }

    internal fun blastThreat(here: Vec3, target: LivingEntity): Vec3? =
        level.getEntitiesOfClass(EndCrystal::class.java, player.boundingBox.inflate(4.2)).firstOrNull {
            val selfDist = it.position().distanceTo(here)
            selfDist < 4.0 && here.y >= it.y - 0.25 && selfDist <= it.position().distanceTo(target.position()) + 0.4
        }?.position() ?: Anchor.nearbyThreat(fight, here, target)

    private fun shouldStepJump(here: Vec3, distance: Double): Boolean {
        val blocked = EdgeGuard.hasStepUp(level, here, heading(fight.yRot.toDouble()))
        val hop = !fight.rules.guardsEdges && distance > 7 && fight.random.nextDouble() < 0.25
        return player.onGround() && fight.forward > 0 && !isCornered && (blocked || hop)
    }

    /**
     * The distance the style holds this tick from [target]; 0 to go in for the hit. A kiter holds back only for a bow
     * or rod it carries and could use on the target from there.
     */
    internal fun keep(target: LivingEntity): Double = when (fight.style) {
        FightingStyle.DEFENSIVE -> if (fight.striking.charging()) KEEP_CHARGING else 0.0
        FightingStyle.KITER -> when {
            fight.runner.readySoon(fight, Skill.BOW) && Ranged.bowLoaded(fight) && fight.hasLineOfSight(target) -> 10.0
            fight.runner.readySoon(fight, Skill.ROD) && fight.hands.has { it.isOf(Items.FISHING_ROD) } &&
                fight.hasLineOfSight(target) -> 5.5
            fight.striking.charging() -> KEEP_CHARGING
            else -> 0.0
        }
        else -> 0.0
    }

    /**
     * Now and then within reach: backs off for a few ticks to draw the opponent in.
     */
    private fun feint(reachDistance: Double) {
        if (fight.tick < feintAt || reachDistance > fight.swingReach() + 0.5) return
        feintAt = fight.tick + fight.random.nextInt(40, 90)
        if (fight.random.nextDouble() < 0.4) feintUntil = fight.tick + fight.random.nextInt(5, 11)
    }

    /**
     * Keys that lead along horizontal unit direction [dir] relative to [yaw].
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    internal fun stepTowardsDirection(dir: Vec3) {
        val radians = fight.yRot.toDouble() * (PI / 180.0)
        val ahead = dir.z * cos(radians) - dir.x * sin(radians)
        val left = dir.x * cos(radians) + dir.z * sin(radians)
        val length = hypot(ahead, left)
        if (length < 0.01) return
        fight.forward = key(ahead / length)
        fight.strafe = key(left / length)
        fight.sprint = fight.forward > 0
    }

    private fun key(share: Double): Float = if (share > 0.38) 1f else if (share < -0.38) -1f else 0f

    /**
     * A short sword block right after a hit under 1.8 rules takes the edge off the return hit.
     *
     * @agent gemini-4-neon
     */
    private fun blockHit() {
        if (fight.runner.active != null || !fight.cpsMode || !fight.hands.mainHand.isSword) {
            blockHitUntil = 0L; return
        }
        val tick = fight.tick
        if (tick - fight.striking.lastAttack == 1L && fight.random.nextDouble() < 0.3 * fight.skillLevel.technique) {
            blockHitUntil = tick + fight.random.nextInt(2, 5)
            fight.body.startUsingItem(InteractionHand.MAIN_HAND)
        } else if (blockHitUntil != 0L && tick >= blockHitUntil) {
            blockHitUntil = 0; fight.body.releaseUsingItem()
        }
    }

    /**
     * Last checks on the keys: never into lava or off an edge.
     *
     * @agent gemini-4-neon
     */
    fun secure() {
        if (!fight.moveControlled && chasing) return
        val hadStrafe = fight.strafe != 0f
        if (player.onGround() && (fight.forward != 0f || hadStrafe) &&
            !EdgeGuard.safeStep(level, player.position(), way())
        ) {
            fight.strafe = 0f; strafeDir = -strafeDir
            if (!hadStrafe || fight.forward == 0f || !EdgeGuard.safeStep(level, player.position(), way())) {
                fight.forward = 0f
            }
        }
    }

    private fun way(): Vec3? {
        val radians = fight.yRot.toDouble() * (PI / 180.0)
        val x = fight.strafe * cos(radians) - fight.forward * sin(radians)
        val z = fight.forward * cos(radians) + fight.strafe * sin(radians)
        val length = hypot(x, z)
        return if (length < 0.01) null else Vec3(x / length, 0.0, z / length)
    }

    fun input(): Input = Input(
        fight.forward > 0, fight.forward < 0, fight.strafe > 0, fight.strafe < 0, fight.jump, fight.sneak,
        fight.sprint && fight.forward > 0 && !fight.sneak,
    )

    companion object {
        private const val HIT_BACK_TICKS = 3
        private const val EXPLAIN_TICKS = 20
        private const val KEEP_CHARGING = 3.5
        private const val CORNER_RANGE = 5.5
        private const val RING_CLOSE = 1.3
        private const val PRESSING = 0.6
        private const val RIM = 5.0
        private const val CLEAR_SIDE = 0.1
        private const val CLOSE = 0.3
        private const val WAIT = 0.1
        private const val SPRINT_STRIDE = 1.4
        private const val WALK_STRIDE = 1.0
        private const val AIR_STRIDE = 0.7
        private const val AIR_TICKS = 4.0

        /**
         * Beyond this the navigator walks to the target; within it the fighter steers itself.
         */
        const val CHASE_RANGE = 8.0

        fun heading(yRot: Double): Vec3 = (yRot * (PI / 180.0)).let { Vec3(-sin(it), 0.0, cos(it)) }
    }
}
