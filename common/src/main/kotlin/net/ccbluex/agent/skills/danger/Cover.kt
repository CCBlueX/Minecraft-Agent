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
package net.ccbluex.agent.skills.danger

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.terrain.sees
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.standsAround
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.entity.AbstractSkeleton
import net.ccbluex.agent.world.entity.Blaze
import net.ccbluex.agent.world.entity.Ghast
import net.ccbluex.agent.world.entity.Mob

/**
 * Walks to the nearest place to dig in: away from lava and ground that burns, and out of sight of what shoots at the
 * player. It stays where it is when there is none.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.takeCover() {
    val player = body.player
    val level = body.level
    val shooters = level.getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(SHOT_RANGE)) {
        (it is AbstractSkeleton || it is Blaze || it is Ghast) && it.isAlive && player.hasLineOfSight(it)
    }
    val terrain = Terrain.live(level)
    val feet = player.blockPosition()
    val spot = standsAround(level, feet).sortedBy { it.distSqr(feet) }.firstOrNull { cell ->
        val body = terrain.box(Vec3.atBottomCenterOf(cell))
        !isHot(level, cell) && shooters.none { terrain.sees(it.eyePosition, body, SHOT_RANGE * 2, null) }
    }
    if (spot == null || spot == feet) return
    listener.step("taking cover at ${spot.toShortString()}")
    goTo(Vec3.atBottomCenterOf(spot), 0.4)
}

/**
 * Whether lava, fire or magma lies within a block of [stand].
 *
 * @agent claude-opus-5-6
 */
private fun isHot(level: BlockGetter, stand: BlockPos): Boolean =
    BlockPos.betweenClosed(stand.offset(-1, -1, -1), stand.offset(1, 2, 1))
        .any { Terrain.isHazard(level.getBlockState(it)) }

private const val SHOT_RANGE = 24.0
