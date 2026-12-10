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

package net.ccbluex.agent.navigation.walk

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3

/**
 * Feet blocks the walk got stuck at, which searches avoid until [FORGET_TICKS] passed or the goal changed.
 *
 * From LiquidBounce: [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L646-L681)
 *
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class StuckSpots {

    val blocks = LongOpenHashSet()

    /**
     * Changes with [blocks], so a search for the set before is not kept.
     */
    var version = 0
        private set

    private var goal: Vec3? = null
    private var age = 0

    /**
     * Whether [pos] was not avoided yet.
     *
     * @agent claude-opus-5-5
     */
    fun add(pos: BlockPos): Boolean {
        if (!blocks.add(pos.asLong())) return false
        version++
        return true
    }

    /**
     * @agent gemini-4-neon
     */
    fun clear() {
        if (blocks.isNotEmpty()) {
            blocks.clear()
            version++
        }
    }

    fun tick(goal: Vec3) {
        val outdated = blocks.isNotEmpty() &&
            (++age > FORGET_TICKS || this.goal.let { it == null || it.distanceToSqr(goal) > Mth.square(GOAL_CHANGE) })
        if (outdated) {
            blocks.clear()
            version++
        }

        if (blocks.isEmpty()) {
            this.goal = goal
            age = 0
        }
    }

    private companion object {
        const val GOAL_CHANGE = 8.0
        const val FORGET_TICKS = 600
    }

}
