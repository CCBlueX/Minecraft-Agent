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

package net.ccbluex.agent.navigation.glide

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.safeFall
import net.ccbluex.agent.pathfinder.glide.ColumnHeights
import net.ccbluex.agent.pathfinder.terrain.Terrain

private const val GROUND_SCAN = 96
private const val GROUND_STEP = 8

/**
 * Live column heights, nearby landing probes and fall-distance checks used by [Gliding].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun NavigationContext.liveGlideHeights(): ColumnHeights = ColumnHeights { x, z ->
    val level = body.level
    if (level.hasChunkAt(x, z)) level.getHeight(x, z) else null
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun NavigationContext.groundNearGlide(position: Vec3, heights: ColumnHeights): Vec3? {
    val level = body.level
    var best: Vec3? = null
    var bestDistance = Double.MAX_VALUE
    val x0 = Mth.floor(position.x)
    val z0 = Mth.floor(position.z)
    for (dx in -GROUND_SCAN..GROUND_SCAN step GROUND_STEP) {
        for (dz in -GROUND_SCAN..GROUND_SCAN step GROUND_STEP) {
            val top = heights.top(x0 + dx, z0 + dz) ?: continue
            val distance = (dx * dx + dz * dz).toDouble()
            if (top > level.minY && top < position.y && distance < bestDistance) {
                best = Vec3(x0 + dx + 0.5, top.toDouble(), z0 + dz + 0.5)
                bestDistance = distance
            }
        }
    }
    return best
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun NavigationContext.isFallingFarForGlide(): Boolean {
    val player = body.player
    val level = body.level
    if (player.deltaMovement.y >= 0.0) {
        return false
    }
    val feet = player.blockPosition()
    for (depth in 0..safeFall() + 1) {
        val pos = feet.below(depth)
        val state = level.getBlockState(pos)
        if (!state.getCollisionShape(level, pos).isEmpty || !state.fluidState.isEmpty) {
            return false
        }
    }
    return true
}

/**
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun NavigationContext.hasGlideGround(goal: Vec3): Boolean =
    Terrain.live(body.level, body.player.motionTraits()).isStandable(BlockPos.containing(goal))
