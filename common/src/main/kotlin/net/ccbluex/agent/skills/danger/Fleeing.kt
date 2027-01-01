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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.BlockGetter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where a straight run from [feet] gets farthest from [danger]: over open ground to the other side, in a tunnel along
 * it; [feet] itself in a dead end.
 *
 * @agent claude-opus-5-6
 */
internal fun wayOut(level: BlockGetter, feet: BlockPos, danger: Vec3): Vec3 = (0 until HEADINGS)
    .map { runFrom(level, feet, PI * 2 * it / HEADINGS) }
    .maxBy { it.distanceTo(danger) }

private fun runFrom(level: BlockGetter, feet: BlockPos, heading: Double): Vec3 {
    var stand = feet
    for (step in 1..FLEE_DISTANCE) {
        val x = feet.x + 0.5 + cos(heading) * step
        val z = feet.z + 0.5 + sin(heading) * step
        stand = stepTo(level, BlockPos.containing(x, stand.y.toDouble(), z)) ?: break
    }
    return Vec3.atBottomCenterOf(stand)
}

/**
 * Where a step to [side] ends: there, one up or up to three down; null where nobody can stand.
 *
 * @agent claude-opus-5-6
 */
internal fun stepTo(level: BlockGetter, side: BlockPos): BlockPos? =
    STEPS.map(side::above).firstOrNull { canStand(level, it) }

private fun canStand(level: BlockGetter, pos: BlockPos): Boolean =
    level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP) &&
        listOf(pos, pos.above()).all {
            level.getBlockState(it).getCollisionShape(level, it).isEmpty && level.getFluidState(it).isEmpty
        }

private const val HEADINGS = 16
private const val FLEE_DISTANCE = 8
private val STEPS = listOf(0, 1, -1, -2, -3)
