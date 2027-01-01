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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Mob

/**
 * Whether [pos] lies in the open, as in a cave where mobs walk, and not just beside a tunnel or a shaft.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public fun isInCave(level: BlockGetter, pos: BlockPos): Boolean = openCells(level, pos) > CAVE

/**
 * Whether the way from [from] to [to] goes into a cave, deeper into one or to where monsters are in one.
 *
 * @agent claude-opus-5-6
 */
internal fun leadsIntoCave(level: Level, from: BlockPos, to: BlockPos): Boolean =
    openCells(level, to).let { it > CAVE && (it > openCells(level, from) || isHaunted(level, to)) }

/**
 * Whether monsters are around [pos], seen or not.
 *
 * @agent claude-opus-5-6
 */
internal fun isHaunted(level: Level, pos: BlockPos): Boolean =
    level.getEntitiesOfClass(Mob::class.java, AABB(pos).inflate(16.0, 6.0, 16.0)) { it is Enemy && it.isAlive }
        .isNotEmpty()

private fun openCells(level: BlockGetter, pos: BlockPos): Int =
    BlockPos.betweenClosed(pos.offset(-4, -2, -4), pos.offset(4, 2, 4))
        .count { level.getBlockState(it).getCollisionShape(level, it).isEmpty }

private const val CAVE = 55
