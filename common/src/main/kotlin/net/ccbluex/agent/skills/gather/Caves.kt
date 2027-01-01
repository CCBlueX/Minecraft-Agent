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

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Mob

/**
 * Whether the way from [from] to [to] goes into a cave, deeper into one or to where monsters are in one.
 *
 * @agent claude-opus-5-6
 */
internal fun leadsIntoCave(level: Level, from: BlockPos, to: BlockPos): Boolean {
    if (to.y >= level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, to.x, to.z) - 2) return false
    return openCells(level, to).let { it > CAVE && it > openCells(level, from) } || isHaunted(level, to)
}

/**
 * Whether the way dug from [from] to [to] passes a cave, see [isWayClosed], or ends where monsters are. The last
 * blocks may open one: what shows in a wall is mined from behind it.
 *
 * @agent claude-opus-5-6
 */
internal fun passesCave(level: Level, from: BlockPos, to: BlockPos): Boolean =
    isHaunted(level, to) || !isWayClosed(level, from, to)

/**
 * Whether the way dug from [from] to [to] stays in the rock, but for its first and last blocks.
 *
 * @agent claude-opus-5-6
 */
internal fun isWayClosed(level: Level, from: BlockPos, to: BlockPos): Boolean = digWay(from, to)
    .filter { !it.closerThan(from, WALL) && !it.closerThan(to, WALL) }
    .none { openCells(level, it) > CAVE || isHaunted(level, it) }

/**
 * Whether [pos] lies in the open or at its edge with monsters around, seen or not.
 *
 * @agent claude-opus-5-6
 */
internal fun isHaunted(level: Level, pos: BlockPos): Boolean = openCells(level, pos) > TUNNELS &&
    level.getEntitiesOfClass(Mob::class.java, AABB(pos).inflate(16.0, 6.0, 16.0)) { it is Enemy && it.isAlive }
        .isNotEmpty()

private fun openCells(level: BlockGetter, pos: BlockPos): Int =
    BlockPos.betweenClosed(pos.offset(-4, -2, -4), pos.offset(4, 2, 4))
        .count { level.getBlockState(it).getCollisionShape(level, it).isEmpty }

/**
 * More open cells around than the player's own tunnels and shafts leave.
 */
private const val TUNNELS = 30

private const val CAVE = 55

private const val WALL = 5.0
