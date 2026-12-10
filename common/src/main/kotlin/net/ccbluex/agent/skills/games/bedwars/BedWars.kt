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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.entity.Player
import java.util.Random

/**
 * Bed Wars as an agent plays it, any team size. Every two seconds or so it weighs what it could do: cover the bed,
 * defend the base, gear up, gather, fetch diamonds or emerald, buy team upgrades, rush a bed, hunt a bedless team or
 * help a teammate, by the state of the round, its traits and what its teammates in [match] already do. Enemies close
 * by or at the bed are fought whatever it does. It leaves generators and drops to its [leaders], puts what it has to
 * spare into the team chest for them, and tells its team what it is up to through [callouts]. Buying goes through
 * the agent's shop ability; without one it plans with what it has.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class BedWars @JvmOverloads constructor(
    override val senses: Senses,
    public val match: Match = Match(),
    public val strategy: Strategy = Strategy.ADAPTIVE,
    private val callouts: Callouts = Callouts.NONE,
    private val random: Random = Random(),
    /**
     * Names of the players the agent serves; without any it keeps every resource for itself. Any case.
     */
    public val leaders: Set<String> = emptySet(),
) : GameMode {

    private var activities: Activities? = null

    override val name: String
        get() = "BedWars"

    override val phase: String
        get() = activities?.activity?.name ?: "WAITING"

    override val goal: String?
        get() = activities?.goal ?: "Waiting"

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    override fun tick(agent: Agent) {
        val current = activities?.takeIf { it.agent === agent } ?: run {
            activities?.stop()
            Activities(
                game = this,
                agent = agent,
                senses = senses,
                match = match,
                strategy = strategy,
                callouts = callouts,
                random = random,
            ).also { activities = it }
        }
        current.tick()
    }

    override fun damaged(agent: Agent, attacker: Entity?) {
        activities?.damaged(attacker)
    }

    override fun stop(agent: Agent) {
        activities?.stop()
        activities = null
    }

    /**
     * Whether the agent may pick [item] up: never one a leader stands by.
     */
    public fun takes(item: ItemEntity): Boolean {
        if (leaders.isEmpty()) return true
        val team = senses.ownTeam ?: return true
        return team.members.none { mate ->
            isLeader(mate) && !mate.isSpectator && mate.level() === item.level() &&
                mate.position().distanceTo(item.position()) < OCCUPIED
        }
    }

    internal fun isLeader(player: Player): Boolean = leaders.any { it.equals(player.scoreboardName, ignoreCase = true) }

    internal fun bedDestroyed(team: String, breaker: Player?) {
        activities?.bedDestroyed(team, breaker)
    }
}
