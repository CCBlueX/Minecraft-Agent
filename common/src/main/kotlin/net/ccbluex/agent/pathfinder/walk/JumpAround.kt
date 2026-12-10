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

package net.ccbluex.agent.pathfinder.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.walk.Course.Companion.HALF_BLOCK

/**
 * Run-up spots tried on the block for a jump around something, up to the edges a player still stands on.
 *
 * @agent gemini-4-neon
 */
private val AROUND_SPOTS: List<Vec3> = doubleArrayOf(-0.25, 0.1, 0.5, 0.9, 1.25).let { along ->
    along.flatMap { x -> along.map { z -> Vec3(x, 0.0, z) } }
        .filter { it.x != HALF_BLOCK || it.z != HALF_BLOCK }
        .sortedBy { Mth.lengthSquared(it.x - HALF_BLOCK, it.z - HALF_BLOCK) }
}

private val AROUND_AIMS = doubleArrayOf(0.0, 0.3, -0.3, 0.7, -0.7, 1.2, -1.2)

/**
 * A jump past something in the way: from rest at spots all over [from], nearest to its middle first, run towards
 * points beside the target and steered back onto it in the air. Only ways clear of the body are simulated.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Jumps.around(from: BlockPos): Jump? {
    var best: Jump? = null
    for (spot in AROUND_SPOTS) {
        val runUp = Vec3(from.x + spot.x, course.fromY, from.z + spot.z)
        if (!course.canStandAt(runUp)) {
            continue
        }
        for (offset in AROUND_AIMS) {
            course.aimBeside(offset)
            if (course.isWayClear(runUp)) {
                best = better(best, fromRest(runUp))
                if (best.has(Jumps.GOOD_MARGIN)) {
                    return best
                }
            }
        }
    }
    return best
}
