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
 * How the fighter moves around its target: the forward ladder (w-tap, minimum reach, feint, kept distance, approach),
 * strafing, jumps, the hit reactions, sword block-hits, and the way inland when a hit would knock it into the void.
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

    /** @agent gemini-4-neon */
    fun move(target: LivingEntity) {
        val here = player.position()
        val distance = Aiming.horizontal(here, target.position())
        val keep = keep(target)
        val gap = distance > 2.5 && EdgeGuard.hasVoidGap(level, here, target.position())
        if (gap && fight.rules.guardsEdges) {
            fight.forward = 0f
            return
        }
        val reachDistance = fight.reachDistance(target)
        val centre = level.takeIf { fight.rules.guardsEdges }?.let {
            EdgeGuard.cornerCentre(it, here, target.position(), reachDistance, fight.flankers, fight.rules.ringCentre)
        }
        isCornered = centre != null && here.horizontalDistanceTo(centre) > 1.5
        if (avoidBlast(here, target) || handleRemoteOrAirborne(here, distance, keep, gap)) return
        if (fight.style == FightingStyle.TRICKSTER) feint(reachDistance)
        fight.forward = computeForward(here, target, reachDistance, keep)
        if (distance < 6.0) strafe(here)
        if (shouldStepJump(here, distance)) fight.jump = true
        applyHitReactions(here, target, centre)
        blockHit()
    }

    private fun avoidBlast(here: Vec3, target: LivingEntity): Boolean {
        if (fight.skillLevel.technique < 0.5 || !player.onGround()) return false
        val origin = blastThreat(here, target) ?: return false
        val away = Vec3(here.x - origin.x, 0.0, here.z - origin.z)
        if (away.lengthSqr() < 1e-4) return false
        stepTowardsDirection(away.normalize(), weave = false)
        return true
    }

    private fun blastThreat(here: Vec3, target: LivingEntity): Vec3? =
        level.getEntitiesOfClass(EndCrystal::class.java, player.boundingBox.inflate(4.2)).firstOrNull {
            val selfDist = it.position().distanceTo(here)
            selfDist < 4.0 && here.y >= it.y - 0.25 && selfDist <= it.position().distanceTo(target.position()) + 0.4
        }?.position() ?: Anchor.nearbyThreat(fight, here, target)

    private fun handleRemoteOrAirborne(here: Vec3, distance: Double, keep: Double, gap: Boolean): Boolean {
        val edgeNear = fight.rules.guardsEdges && EdgeGuard.nearestVoidDistance(level, here, 5.5) < 5.0
        val onBridge = isOnNarrowBridge(here)
        val canChase = player.onGround() && (!isCornered && !edgeNear || onBridge && !gap) &&
            fight.flankers.none { Aiming.horizontal(here, it.position()) <= CHASE_RANGE }
        return when {
            !player.onGround() && player.hurtTime > 0 -> { airBrake(here, edgeNear || isCornered); true }
            canChase && (distance > maxOf(CHASE_RANGE, keep + 2) || gap) -> { chasing = true; true }
            edgeNear && !isCornered && !onBridge && distance > CHASE_RANGE -> {
                EdgeGuard.inlandDirection(level, here)?.let { stepTowardsDirection(it, weave = false) }
                true
            }
            else -> false
        }
    }

    private fun isOnNarrowBridge(here: Vec3): Boolean {
        if (!fight.rules.guardsEdges) return false
        val rad = fight.yRot.toDouble() * (PI / 180.0)
        val side = Vec3(cos(rad) * 0.9, 0.0, sin(rad) * 0.9)
        return !EdgeGuard.hasFloor(level, here.add(side), EdgeGuard.VOID_DEPTH) &&
            !EdgeGuard.hasFloor(level, here.subtract(side), EdgeGuard.VOID_DEPTH) &&
            EdgeGuard.hasFloor(level, here.add(heading(fight.yRot.toDouble()).scale(0.9)), EdgeGuard.VOID_DEPTH)
    }

    private fun airBrake(here: Vec3, preferInland: Boolean) {
        wtapTicks = 0
        val ring = fight.rules.ringCentre?.subtract(here)?.horizontal()?.takeIf { it.lengthSqr() > 0.64 }?.normalize()
        val inland = ring ?: if (preferInland) EdgeGuard.inlandDirection(level, here) else null
        inland?.let { stepTowardsDirection(it, weave = false) } ?: run {
            fight.forward = 1f; fight.sprint = true
        }
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun computeForward(here: Vec3, target: LivingEntity, reachDistance: Double, keep: Double): Float {
        if (wtapTicks > 0 && player.onGround() && player.hurtTime == 0) {
            wtapTicks--
            return backUpIfSafe(here, stap)
        }
        return when {
            fight.minReach() > 0 && reachDistance < fight.minReach() + 0.4 -> -1f
            fight.tick < feintUntil -> backUpIfSafe(here)
            keep > 0 && reachDistance < keep + 0.4 -> backUpIfSafe(here, reachDistance < keep - 0.4)
            else -> shouldSpaceWaiting(here, target, reachDistance)
                ?: if (reachDistance >= 0.6) 1f.also { fight.sprint = true } else backUpIfSafe(here)
        }
    }

    private fun backUpIfSafe(here: Vec3, shouldBackUp: Boolean = true): Float =
        if (shouldBackUp && safeToBackUp(here)) -1f else 0f

    private fun safeToBackUp(here: Vec3): Boolean = !fight.rules.guardsEdges ||
        EdgeGuard.hasFloorAlong(level, here, heading(fight.yRot.toDouble()).scale(-1.0), 5.5)

    private fun shouldSpaceWaiting(here: Vec3, target: LivingEntity, reachDistance: Double): Float? {
        val grounded = player.onGround() && player.hurtTime == 0 && !isCornered && fight.rules.ringCentre == null
        val soloModern = !fight.cpsMode && fight.skillLevel.technique >= 0.5 && fight.flankers.isEmpty()
        val lead = (fight.body.latencyMillis / 50).coerceAtMost(2)
        val waiting = target.hurtTime > lead + 2 || fight.striking.charging()
        if (!grounded || !soloModern || !waiting || reachDistance >= KEEP_CHARGING) return null
        return if (reachDistance < 2.95 && safeToBackUp(here)) -1f else 0f
    }

    private fun shouldStepJump(here: Vec3, distance: Double): Boolean {
        val blocked = EdgeGuard.hasStepUp(level, here, heading(fight.yRot.toDouble()))
        val hop = !fight.rules.guardsEdges && distance > 7 && fight.random.nextDouble() < 0.25
        return player.onGround() && fight.forward > 0 && !isCornered && (blocked || hop)
    }

    private fun applyHitReactions(here: Vec3, target: LivingEntity, centre: Vec3?) {
        if (fight.tick <= fight.striking.hitBackUntil && fight.forward == 0f && wtapTicks == 0) {
            fight.forward = 1f; fight.sprint = true
        }
        if (resetJump && !isCornered) {
            fight.jump = true
            if (fight.forward >= 0) fight.forward = 1f.also { fight.sprint = true }
        }
        val keepWtap = wtapTicks > 0 && target.hurtTime > 4 &&
            EdgeGuard.nearestVoidDistance(level, here, 3.0) >= 2.0
        if (isCornered && centre != null && !keepWtap) {
            fight.jump = false
            val inland = centre.subtract(here).horizontal()
            if (inland.lengthSqr() > 1e-4) {
                val all = buildList(fight.flankers.size + 1) { add(target); addAll(fight.flankers) }
                stepTowardsDirection(EdgeGuard.escapeDirection(level, here, inland.normalize(), all))
            }
        }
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
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun strafe(here: Vec3) {
        fight.strafe = when (fight.rules.strafe) {
            Rules.Strafe.LEFT -> 1f
            Rules.Strafe.RIGHT -> -1f
            Rules.Strafe.FREE -> 0f
        }
        if (fight.strafe != 0f) return
        val chance = fight.skillLevel.strafe * fight.style.strafe
        if (fight.tick >= strafeSwitchAt) {
            if (fight.random.nextBoolean()) strafeDir = -strafeDir
            strafing = fight.random.nextDouble() < chance
            strafeSwitchAt = fight.tick + fight.random.nextInt(10, 36)
        }
        val chosen = chooseStrafeDir(here, chance) ?: return
        strafeDir = chosen; fight.strafe = chosen.toFloat()
    }

    private fun chooseStrafeDir(here: Vec3, chance: Double): Int? {
        val ring = fight.rules.ringCentre?.takeIf { chance > 0 }
        val inland = if (chance > 0 && fight.rules.guardsEdges) EdgeGuard.inlandDirection(level, here, 7.5) else null
        return when {
            ring != null -> towards(here, ring)
            chance > 0 && fight.flankers.isNotEmpty() ->
                safeStrafeDir(here, EdgeGuard.herdStrafe(here, fight.yRot, fight.flankers) ?: strafeDir)
            inland != null -> safeStrafeDir(here, towards(here, here.add(inland.scale(4.0))))
            strafing -> safeStrafeDir(here, strafeDir)
            else -> null
        }
    }

    private fun safeStrafeDir(here: Vec3, wanted: Int): Int =
        if (fight.rules.guardsEdges) EdgeGuard.safeStrafeDir(level, here, fight.yRot, wanted, 4.5) else wanted

    /**
     * The strafe side that leads towards [centre]: 1 for left.
     */
    private fun towards(here: Vec3, centre: Vec3): Int {
        if (Aiming.horizontal(here, centre) < 0.9) return strafeDir
        val radians = fight.yRot.toDouble() * (PI / 180.0)
        val dot = (centre.x - here.x) * cos(radians) + (centre.z - here.z) * sin(radians)
        return if (dot >= 0) 1 else -1
    }

    /**
     * Keys that lead along horizontal unit direction [dir] relative to [yaw].
     *
     * @agent gemini-4-neon
     */
    internal fun stepTowardsDirection(dir: Vec3, weave: Boolean = true) {
        val radians = fight.yRot.toDouble() * (PI / 180.0)
        val ahead = dir.z * cos(radians) - dir.x * sin(radians)
        val left = dir.x * cos(radians) + dir.z * sin(radians)
        val length = hypot(ahead, left)
        if (length < 0.01) return
        fight.forward = key(ahead / length)
        val side = key(left / length)
        val fallback = if (weave) safeStrafeDir(player.position(), strafeDir).toFloat() else 0f
        fight.strafe = if (side != 0f) side else fallback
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
        if (fight.rules.guardsEdges) EdgeGuard.guardEdges(fight, way())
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
        private const val KEEP_CHARGING = 3.5

        /**
         * Beyond this the navigator walks to the target; within it the fighter steers itself.
         */
        const val CHASE_RANGE = 8.0

        /** @agent gemini-4-neon */
        fun canKnockOff(attacker: Vec3, here: Vec3, hasGround: (Vec3) -> Boolean): Boolean =
            EdgeGuard.canKnockOff(attacker, here, hasGround)
        /** @agent gemini-4-neon */
        fun groundCentre(here: Vec3, hasGround: (Vec3) -> Boolean): Vec3? = EdgeGuard.groundCentre(here, hasGround)
        fun heading(yRot: Double): Vec3 = (yRot * (PI / 180.0)).let { Vec3(-sin(it), 0.0, cos(it)) }
    }
}
