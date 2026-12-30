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

import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.LivingEntity

/**
 * A hit this recent turns the fighter to the attacker.
 */
internal const val TURN_TICKS = 40

/**
 * Another opponent this many blocks closer than the current target takes over.
 */
internal const val CLOSER = 2.0

/**
 * Snapshot of the candidate entities evaluated by [chooseTarget].
 *
 * @agent gemini-4-neon
 */
internal data class TargetCandidates<T : Any>(
    val engaged: T? = null,
    val attacker: T? = null,
    val sinceHit: Long = Long.MAX_VALUE,
    val current: T? = null,
    val nearest: T? = null,
    val hunts: Boolean = true,
)

/**
 * The target to fight from [candidates]: [TargetCandidates.engaged] wherever it is; else [TargetCandidates.attacker]
 * when it hit within [TURN_TICKS] ticks; when [TargetCandidates.hunts], [TargetCandidates.current] unless
 * [TargetCandidates.nearest] is more than [CLOSER] blocks closer; else the attacker. Only candidates [inArea] count
 * besides the engaged one. Callers pass only valid candidates in range.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun <T : Any> chooseTarget(
    candidates: TargetCandidates<T>,
    inArea: (T) -> Boolean,
    distance: (T) -> Double,
): T? {
    if (candidates.engaged != null) return candidates.engaged
    val hitter = candidates.attacker?.takeIf(inArea)
    if (hitter != null && candidates.sinceHit <= TURN_TICKS) return hitter
    if (!candidates.hunts) return hitter
    val closest = candidates.nearest?.takeIf(inArea)
    val kept = candidates.current?.takeIf(inArea)
    val shouldKeep = kept != null && (closest == null || distance(kept) <= distance(closest) + CLOSER)
    return if (shouldKeep) kept else (closest ?: hitter)
}

/**
 * Whether [entity] stands in the rules' area; true without one.
 *
 * @agent claude-opus-5-5
 */
internal fun BuiltInFight.inArea(entity: Entity): Boolean = rules.area?.contains(entity.position()) != false

/**
 * The nearest opponent in sight, within the rules' range and area.
 *
 * @agent claude-opus-5-5
 */
internal fun BuiltInFight.nearestOpponent(agent: Agent): LivingEntity? {
    val senses = agent.senses
    return body.players()
        .filter { it !== player && it.distanceToSqr(player) <= rules.range * rules.range && valid(it) }
        .filter { senses?.isOpponent(it) ?: !it.isInvisible }
        .filter { inArea(it) && player.hasLineOfSight(it) }
        .minByOrNull { it.distanceToSqr(player) }
}

private const val FLANK_RANGE = 11.0
private const val PEEL_MARGIN = 0.8
private const val PEEL_CLOSER = 0.8
private const val SWITCH_CLOSE_RANGE = 5.5
private const val SWITCH_CLOSER_MARGIN = 0.5
private const val FINISH_CHASE_RANGE = 7.5
private const val LETHAL_CHASE_RANGE = 8.5
private const val FINISH_MELEE_HP = 14.0
private const val FINISH_FIST_HP = 19.0
private const val LETHAL_MELEE_HP = 6.5
private const val LETHAL_FIST_HP = 2.0
private const val FINISH_HP_ADVANTAGE = 2.0
private const val PROACTIVE_HOSTILE_RANGE = 7.0
private const val PEEL_URGENT_RANGE = 2.75
private const val KNOCKOFF_CHASE_RANGE = 5.5
private const val SAFE_KNOCKOFF_SELF_EDGE = 5.5
private const val THREAT_FACE_DEGREES = 55.0

/**
 * Other live hostile players within melee-flank range besides [primary].
 *
 * @agent gemini-4-neon
 */
internal fun BuiltInFight.nearbyFlankers(agent: Agent, primary: LivingEntity): List<LivingEntity> {
    val senses = agent.senses
    val rangeSqr = FLANK_RANGE * FLANK_RANGE
    return body.players().filter { other ->
        other !== player &&
            other !== primary &&
            valid(other) &&
            other.distanceToSqr(player) <= rangeSqr &&
            (senses?.isOpponent(other) ?: !other.isInvisible)
    }
}

/**
 * Flankers actively threatening the fighter: known opponents, recent attackers, or nearby players facing us.
 *
 * @agent gemini-4-neon
 */
internal fun BuiltInFight.activeThreats(agent: Agent, primary: LivingEntity): List<LivingEntity> {
    val senses = agent.senses
    return flankers.filter { other ->
        other !== primary && (
            senses?.isOpponent(other) == true ||
                (recentAttackers[other.id] ?: 0L) > tick ||
                Shielding.facesMe(this, other, THREAT_FACE_DEGREES)
            )
    }
}

/**
 * The entity to focus melee aim and strikes on this tick: prefers finishing a low-health hostile within reach,
 * peeling a closer attacker while [primary] is invulnerable, or engaging a close confirmed attacker while [primary]
 * is far away.
 *
 * @agent gemini-4-neon
 */
internal fun BuiltInFight.combatFocus(agent: Agent, primary: LivingEntity): LivingEntity {
    if (skillLevel.technique < 0.5 || runner.active != null || !rules.attacks || flankers.isEmpty()) {
        return primary
    }
    val hostiles = visibleHostiles(agent)
    if (hostiles.isEmpty()) return primary

    val lead = (body.latencyMillis / 50).coerceAtMost(2)
    val reach = swingReach() + PEEL_MARGIN
    val primaryDist = reachDistance(primary)
    val primaryBusy = !cpsMode && primary.hurtTime > lead || primaryDist > reach
    val primaryLife = Striking.life(primary)
    val inReach = hostiles.filter { it.hurtTime <= lead && reachDistance(it) <= reach }
    val primaryKnockOff = !primaryBusy && rules.guardsEdges &&
        EdgeGuard.canKnockOffTarget(body.level, player.position(), primary.position())

    val holdForFinish = shouldHoldForFinish(primary, primaryLife, primaryDist, lead)
    val meleePick = knockOffInReach(inReach, primaryKnockOff)
        ?: finishCandidate(inReach, primaryLife, Double.POSITIVE_INFINITY)
        ?: peelCandidate(inReach, primaryBusy, primaryDist, holdForFinish)
    if (meleePick != null) return meleePick
    if (isPrimaryInSwing(primary, primaryDist, lead)) return primary
    val lethal = lethalCandidate(hostiles, primaryLife, primaryDist, lead)
    if (lethal != null) return lethal
    if (!primaryBusy) return primary
    return finishCandidate(hostiles, primaryLife, finishCap())
        ?: knockOffClose(hostiles, primaryKnockOff)
        ?: closerCandidate(hostiles, primaryDist, primaryLife)
        ?: primary
}

private fun BuiltInFight.shouldHoldForFinish(
    primary: LivingEntity,
    primaryLife: Double,
    primaryDist: Double,
    lead: Int,
): Boolean {
    if (primary.hurtTime > lead + 3) return false
    val lethalClose = primaryLife <= lethalCap() && primaryDist <= minOf(LETHAL_CHASE_RANGE, swingReach() + 1.0)
    val meleeFinish = !cpsMode && (hands.mainHand.isSword || hands.mainHand.isAxe) &&
        primaryLife <= FINISH_MELEE_HP && primaryDist <= swingReach() + 0.8
    return lethalClose || meleeFinish
}

private fun BuiltInFight.isPrimaryInSwing(primary: LivingEntity, primaryDist: Double, lead: Int): Boolean =
    (cpsMode || primary.hurtTime <= lead) && primaryDist <= swingReach() + 0.15

private fun BuiltInFight.visibleHostiles(agent: Agent): List<LivingEntity> {
    val senses = agent.senses
    return flankers.filter { other ->
        val hostile = when {
            senses != null -> senses.isOpponent(other)
            (recentAttackers[other.id] ?: 0L) > tick -> true
            else -> reachDistance(other) <= PROACTIVE_HOSTILE_RANGE &&
                Shielding.facesMe(this, other, THREAT_FACE_DEGREES)
        }
        hostile && hasLineOfSight(other)
    }
}

private fun BuiltInFight.finishCap(): Double =
    if (hands.mainHand.isSword || hands.mainHand.isAxe) FINISH_MELEE_HP else FINISH_FIST_HP

private fun BuiltInFight.lethalCap(): Double =
    if (hands.mainHand.isSword || hands.mainHand.isAxe) LETHAL_MELEE_HP else LETHAL_FIST_HP

private fun BuiltInFight.lethalCandidate(
    hostiles: List<LivingEntity>,
    primaryLife: Double,
    primaryDist: Double,
    lead: Int,
): LivingEntity? {
    val cap = lethalCap()
    if (primaryLife <= cap && primaryDist <= swingReach() + 1.5) return null
    return hostiles.filter { other ->
        val life = Striking.life(other)
        life <= cap &&
            life <= primaryLife - FINISH_HP_ADVANTAGE &&
            other.hurtTime <= lead + 3 &&
            reachDistance(other) <= LETHAL_CHASE_RANGE
    }.minWithOrNull(compareBy<LivingEntity>(Striking::life).thenBy(::reachDistance))
}

private fun BuiltInFight.knockOffInReach(
    inReach: List<LivingEntity>,
    primaryKnockOff: Boolean,
): LivingEntity? = if (!primaryKnockOff && rules.guardsEdges) {
    inReach
        .filter { EdgeGuard.canKnockOffTarget(body.level, player.position(), it.position()) }
        .minByOrNull(::reachDistance)
} else {
    null
}

private fun BuiltInFight.finishAdvantage(): Double =
    if (hands.mainHand.isSword || hands.mainHand.isAxe) FINISH_HP_ADVANTAGE else 1.0

private fun BuiltInFight.finishCandidate(
    candidates: List<LivingEntity>,
    primaryLife: Double,
    lifeCap: Double,
): LivingEntity? = candidates.filter { other ->
    val life = Striking.life(other)
    reachDistance(other) <= FINISH_CHASE_RANGE &&
        life <= lifeCap &&
        life <= primaryLife - finishAdvantage()
}.minWithOrNull(compareBy<LivingEntity>(Striking::life).thenBy(::reachDistance))

private fun BuiltInFight.peelCandidate(
    inReach: List<LivingEntity>,
    primaryBusy: Boolean,
    primaryDist: Double,
    holdForFinish: Boolean,
): LivingEntity? = inReach
    .filter { other ->
        val dist = reachDistance(other)
        if (holdForFinish) dist <= PEEL_URGENT_RANGE else primaryBusy || dist < primaryDist - PEEL_CLOSER
    }
    .minWithOrNull(compareBy<LivingEntity>(Striking::life).thenBy(::reachDistance))

private fun BuiltInFight.knockOffClose(
    hostiles: List<LivingEntity>,
    primaryKnockOff: Boolean,
): LivingEntity? {
    val safeEdge = !primaryKnockOff && rules.guardsEdges &&
        EdgeGuard.nearestVoidDistance(body.level, player.position(), SAFE_KNOCKOFF_SELF_EDGE) >= SAFE_KNOCKOFF_SELF_EDGE
    if (!safeEdge) return null
    return hostiles
        .filter { other ->
            reachDistance(other) <= KNOCKOFF_CHASE_RANGE &&
                EdgeGuard.canKnockOffTarget(body.level, player.position(), other.position())
        }
        .minByOrNull(::reachDistance)
}

private fun BuiltInFight.closerCandidate(
    hostiles: List<LivingEntity>,
    primaryDist: Double,
    primaryLife: Double,
): LivingEntity? = if (primaryDist > swingReach() + 0.5) {
    hostiles
        .filter { other ->
            val dist = reachDistance(other)
            val keepFinishing = primaryLife <= finishCap() && primaryDist <= FINISH_CHASE_RANGE &&
                Striking.life(other) > primaryLife + FINISH_HP_ADVANTAGE && dist > swingReach() + 0.3
            val keepLethal = primaryLife <= lethalCap() && primaryDist <= LETHAL_CHASE_RANGE &&
                Striking.life(other) > primaryLife + FINISH_HP_ADVANTAGE && dist > swingReach() + 0.1
            !keepFinishing && !keepLethal && dist <= SWITCH_CLOSE_RANGE && dist < primaryDist - SWITCH_CLOSER_MARGIN
        }
        .minWithOrNull(compareBy<LivingEntity>(Striking::life).thenBy(::reachDistance))
} else {
    null
}
