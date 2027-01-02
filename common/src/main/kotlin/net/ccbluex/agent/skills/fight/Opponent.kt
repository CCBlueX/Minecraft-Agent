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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.world.entity.LivingEntity

/**
 * Somebody the fighter could hit next, as [Tactics.targets] scores them.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Opponent internal constructor(
    public val entity: LivingEntity,
    public val distance: Double,
    public val reach: Double,
    public val isEngaged: Boolean,
    public val isVulnerable: Boolean,
    public val isAtEdge: Boolean,
) {
    public val life: Double get() = Striking.life(entity)
    public val isInReach: Boolean get() = distance <= reach
}

/** @agent claude-opus-5-6 */
internal object Opponents {

    val DEFAULT: List<Score<Opponent>> = listOf(
        Score("engaged", 0.1) { if (it.isEngaged) 1.0 else 0.0 },
        Score("near", 1.0) { (it.reach - it.distance).coerceAtMost(0.0) },
        Score("vulnerable", 1.5) { if (it.isVulnerable && it.isInReach) 1.0 else 0.0 },
        Score("weak", 1.5) { -it.life / it.entity.maxHealth },
        Score("edge", 1.0) { if (it.isAtEdge && it.isInReach) 1.0 else 0.0 },
    )
}

/** @agent claude-opus-5-6 */
internal fun BuiltInFight.pickFocus(agent: Agent, primary: LivingEntity): LivingEntity {
    val threats = flankers.filter { threatens(agent, it) && hasLineOfSight(it) }
    if (skillLevel.technique < 0.5 || runner.active != null || !rules.attacks || threats.isEmpty()) return primary
    val here = player.position()
    val options = (listOf(primary) + threats).map { opponent(it, primary, here) }
    val best = options.maxBy { tactics.targets.of(it) }
    if (best.entity !== focus && best.entity !== primary) {
        agent.decide(
            "focus ${best.entity.scoreboardName}", tactics.targets.of(best), tactics.targets.reason(best, options),
        )
    }
    return best.entity
}

/** @agent claude-opus-5-6 */
private fun BuiltInFight.opponent(entity: LivingEntity, primary: LivingEntity, here: Vec3): Opponent = Opponent(
    entity = entity,
    distance = reachDistance(entity),
    reach = swingReach(),
    isEngaged = entity === primary,
    isVulnerable = cpsMode || entity.hurtTime <= latencyTicks,
    isAtEdge = rules.guardsEdges && EdgeGuard.canKnockOffTarget(body.level, here, entity.position()),
)

/**
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
private fun BuiltInFight.threatens(agent: Agent, other: LivingEntity): Boolean =
    agent.senses?.isOpponent(other) ?: (
        rules.retaliates && (recentAttackers[other.id] ?: 0L) > tick ||
            rules.hunts && Shielding.facesMe(this, other, 55.0)
        )
