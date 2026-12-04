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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.world.entity.Player
import kotlin.math.abs
import kotlin.math.hypot

private const val RUSH_RANGE = 16.0
private const val RUSH_HEIGHT = 6.0

/**
 * An enemy this close is fought where it stands, bridge or not: it hits from there.
 */
private const val MEET_REACH = 3.5
private const val END_SEARCH = 12

/**
 * Whether the agent at [own] waits at its island's bridge end for an enemy at [enemy] coming over a bridge, rather
 * than walking out to it, where one hit knocks either into the void: the enemy is out on a bridge ([enemyOnIsland]
 * false), [approaching] the island at [island] and close to it, the agent is on that island, and the enemy is not yet
 * within [MEET_REACH].
 *
 * @agent claude-opus-5-5
 */
internal fun waitsAtBridgeEnd(own: Vec3, island: Vec3, enemy: Vec3, enemyOnIsland: Boolean, approaching: Boolean): Boolean =
    !enemyOnIsland && approaching &&
        own.horizontalDistanceTo(island) <= SkyWars.ISLAND_RADIUS + 2 &&
        enemy.horizontalDistanceTo(island) <= RUSH_RANGE &&
        abs(enemy.y - own.y) <= RUSH_HEIGHT &&
        own.distanceTo(enemy) > MEET_REACH

/**
 * The solid ground where the island at [island] ends towards [towards]: walking out from the island's middle, the
 * spot a step before the last one whose ground reaches a block to either side, so a bridge one block wide does not
 * count. The middle when no spot that way is that wide, null without ground under the middle.
 *
 * @agent claude-opus-5-5
 */
internal fun Terrain.bridgeEnd(island: Vec3, towards: Vec3): Vec3? {
    val dx = towards.x - island.x
    val dz = towards.z - island.z
    val length = hypot(dx, dz)
    val ux = if (length < 1) 0.0 else dx / length
    val uz = if (length < 1) 0.0 else dz / length
    var last: Vec3? = null
    var before: Vec3? = null
    for (step in 0..minOf(length.toInt(), END_SEARCH)) {
        val x = island.x + ux * step
        val z = island.z + uz * step
        val ground = groundNear(x, island.y, z) ?: break
        if (step > 0 && (groundNear(x - uz, island.y, z + ux) == null || groundNear(x + uz, island.y, z - ux) == null)) {
            break
        }
        before = last
        last = ground
    }
    return before ?: last
}

/**
 * The nearest enemy the agent waits for at its bridge end, with that end; null for none.
 *
 * @agent claude-opus-5-5
 */
internal fun Round.rusher(): Pair<Player, Vec3>? {
    val own = player.position()
    val rusher = enemies()
        .filter { waitsAtBridgeEnd(own, island, it.position(), onIsland(it.position()), approaches.isApproaching(it)) }
        .minByOrNull { it.distanceToSqr(player) } ?: return null
    return terrain.bridgeEnd(island, rusher.position())?.let { rusher to it }
}

private fun Terrain.groundNear(x: Double, y: Double, z: Double): Vec3? =
    groundUnder(Mth.floor(x), Mth.floor(y) + 2, Mth.floor(z), 5)

/**
 * Which enemies came closer to a point since the last [sample], a second before.
 *
 * @agent claude-opus-5-5
 */
internal class Approaches {

    private val distances = HashMap<Int, Double>()
    private val approaching = HashSet<Int>()

    fun sample(enemies: List<Player>, to: Vec3) {
        val seen = HashSet<Int>()
        for (enemy in enemies) {
            val distance = enemy.position().horizontalDistanceTo(to)
            val last = distances[enemy.id]
            if (last != null && distance < last - CLOSER) approaching += enemy.id else approaching -= enemy.id
            distances[enemy.id] = distance
            seen += enemy.id
        }
        distances.keys.retainAll(seen)
        approaching.retainAll(seen)
    }

    fun isApproaching(enemy: Player): Boolean = enemy.id in approaching

    companion object {
        const val TICKS = 20
        const val CLOSER = 0.3
    }
}
