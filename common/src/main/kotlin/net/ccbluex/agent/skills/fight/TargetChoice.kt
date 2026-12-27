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

private const val FLANK_RANGE = 7.0
private const val PEEL_MARGIN = 0.6
private const val PEEL_CLOSER = 0.8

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
 * The entity to focus melee aim and strikes on this tick: [primary], or a closer confirmed attacker to peel while
 * [primary] is invulnerable or out of reach.
 *
 * @agent gemini-4-neon
 */
internal fun BuiltInFight.combatFocus(agent: Agent, primary: LivingEntity): LivingEntity {
    if (skillLevel.technique < 0.5 || runner.active != null || !rules.attacks || flankers.isEmpty()) {
        return primary
    }
    val lead = (body.latencyMillis / 50).coerceAtMost(2)
    val reach = swingReach() + PEEL_MARGIN
    val primaryDist = reachDistance(primary)
    val primaryBusy = !cpsMode && primary.hurtTime > lead || primaryDist > reach
    val senses = agent.senses
    val peel = flankers
        .filter { other ->
            val hostile = senses?.isOpponent(other) == true || (recentAttackers[other.id] ?: 0L) > tick
            hostile && other.hurtTime <= lead && hasLineOfSight(other)
        }
        .filter { other ->
            val dist = reachDistance(other)
            dist <= reach && (primaryBusy || dist < primaryDist - PEEL_CLOSER)
        }
        .minByOrNull(::reachDistance)
    return peel ?: primary
}
