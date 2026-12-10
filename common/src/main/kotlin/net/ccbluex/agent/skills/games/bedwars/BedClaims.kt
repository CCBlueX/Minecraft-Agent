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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.games.centroidOrNull
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.DyeColor

/**
 * The own spawn, once the player stands on the ground at [at] [seconds] into the round: there when it is more than 24
 * blocks from [start], as servers teleport from the waiting lobby after announcing the start; [start] itself once
 * the player stayed for 2 seconds, as servers that teleport first. Null while it may still be teleported.
 *
 * @agent claude-sonnet-5-5
 */
internal fun islandSpawn(start: Vec3?, at: Vec3, seconds: Int): Vec3? = when {
    start == null || start.distanceTo(at) > 24.0 -> at
    seconds >= 2 -> start
    else -> null
}

/**
 * The bed of each of [teams], the own team first: by color where the beds' colors tell the teams apart; else, as
 * on 1.8 servers whose beds all show red, the free bed nearest to where the team was [seen], within 24 blocks.
 * A bed [claimed] before stays its team's while unloaded, or while it stands when beds share a color.
 * Each half of a bed counts as the bed.
 *
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
internal fun claimBeds(
    beds: List<BlockPos>,
    teams: List<String>,
    byColor: Boolean,
    colored: (team: String, bed: BlockPos) -> Boolean,
    seen: (team: String) -> Vec3?,
    claimed: Map<String, BlockPos>,
    isLoaded: (BlockPos) -> Boolean = { true },
): Map<String, BlockPos> {
    val claims = LinkedHashMap<String, BlockPos>()
    for (team in teams) {
        val prev = claimed[team] ?: continue
        if (!isLoaded(prev) || (!byColor && prev in beds)) {
            claims[team] = prev
        }
    }
    for (team in teams) {
        if (team in claims) continue
        val near = seen(team)
        val free = beds.filter { bed -> claims.values.none { it.distManhattan(bed) <= 1 } }
        val bed = when {
            byColor -> free.filter { colored(team, it) }
                .minByOrNull { if (near == null) 0.0 else it.distToCenterSqr(near) }
            near == null -> null
            else -> free.filter { it.distToCenterSqr(near) <= 24.0 * 24.0 }
                .minByOrNull { it.distToCenterSqr(near) }
        }
        bed?.let { claims[team] = it }
    }
    return claims
}

/**
 * A bed for each of [teams] that no player was seen by yet, where beds do not show their team's color: the free
 * beds left after the [claimed] ones, nearest to [from] first. A broken bed is gone from the level, so each of them
 * belongs to a team still in the round, only perhaps not the one it is given; the guess is made again every scan.
 *
 * @agent claude-opus-5-5
 */
internal fun guessBeds(
    beds: List<BlockPos>,
    teams: List<String>,
    claimed: Map<String, BlockPos>,
    from: Vec3?,
): Map<String, BlockPos> {
    val taken = ArrayList(claimed.values)
    val free = beds.sortedBy { if (from == null) 0.0 else it.distToCenterSqr(from) }
    val guesses = HashMap<String, BlockPos>()
    for (team in teams) {
        val bed = free.firstOrNull { bed -> taken.none { it.distManhattan(bed) <= 1 } } ?: break
        guesses[team] = bed
        taken += bed
    }
    return guesses
}

/**
 * Colors of a bed that count for a team's [color] (e.g. lime/green and cyan/light blue).
 *
 * @agent claude-opus-5-5
 */
internal fun bedColors(color: DyeColor): Set<DyeColor> = when (color) {
    DyeColor.LIME, DyeColor.GREEN -> setOf(DyeColor.LIME, DyeColor.GREEN)
    DyeColor.CYAN, DyeColor.LIGHT_BLUE -> setOf(DyeColor.CYAN, DyeColor.LIGHT_BLUE)
    else -> setOf(color)
}

/**
 * Where [players] stand on average; null for none.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun middleOf(players: List<Player>): Vec3? = players.map { it.position() }.centroidOrNull()
