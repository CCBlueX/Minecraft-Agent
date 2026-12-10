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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.canHarvest
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockTags
import kotlin.math.hypot

private const val DUG_MAX = 40
private const val INNER_RING = 2.5
private const val DIG_DEPTH = 4

/**
 * Whether more blocks may be dug this round.
 *
 * @agent claude-opus-5-5
 */
internal val Round.canDig: Boolean
    get() = dugCount < DUG_MAX

/**
 * A block on top of the own island that gives something to build with, away from where the agent stands and from
 * the chests: in a ring around the island, the first block of each column within [DIG_DEPTH] below it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Round.digCandidate(): BlockPos? {
    if (!canDig) return null
    val feet = player.blockPosition().below()
    val eye = player.eyePosition
    val top = Mth.floor(island.y) - 1
    val radius = SkyWars.ISLAND_RADIUS.toInt()
    var best: BlockPos? = null
    var bestDistance = Double.MAX_VALUE
    for (dx in -radius..radius) {
        for (dz in -radius..radius) {
            val across = hypot(dx.toDouble(), dz.toDouble())
            if (across < INNER_RING || across > SkyWars.ISLAND_RADIUS) continue
            val pos = columnBlock(Mth.floor(island.x) + dx, Mth.floor(island.z) + dz, top, feet) ?: continue
            val distance = Vec3.atCenterOf(pos).distanceToSqr(eye)
            if (distance < bestDistance) {
                best = pos
                bestDistance = distance
            }
        }
    }
    return best
}

private fun Round.columnBlock(x: Int, z: Int, top: Int, feet: BlockPos): BlockPos? {
    val level = agent.body.level
    val y = (top downTo top - DIG_DEPTH + 1)
        .firstOrNull { !level.getBlockState(BlockPos(x, it, z)).isAir } ?: return null
    val pos = BlockPos(x, y, z)
    val state = level.getBlockState(pos)
    if (!terrain.isPassable(pos.x, pos.y + 1, pos.z) || pos == feet || nearChest(pos)) return null
    if (isAvoided(pos) || !givesBlock(state)) return null
    return pos
}

/**
 * @agent claude-opus-5-5
 */
private fun Round.nearChest(pos: BlockPos): Boolean =
    BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 1, 1))
        .any { agent.body.level.getBlockState(it).hasBlockEntity() }

/**
 * Whether digging the block drops something to build with, with a tool the agent carries if it needs one.
 *
 * @agent claude-opus-5-5
 */
private fun Round.givesBlock(state: BlockState): Boolean {
    if (state.hasBlockEntity() || state.`is`(BlockTags.LEAVES) || state.`is`(BlockTags.IMPERMEABLE)) return false
    if (!isBuildingBlock(state.block.asItem().getDefaultInstance())) return false
    return agent.canHarvest(state)
}

/**
 * Walks up to the block at [point] and digs it; what to leave alone when it could not.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Round.gather(point: Vec3): Any? {
    val pos = BlockPos.containing(point)
    val state = agent.body.level.getBlockState(pos)
    if (state.isAir || !givesBlock(state)) return null
    goal = "Gathering blocks"
    if (!agent.dig(pos, forDrops = true)) return pos
    dugCount++
    return null
}
