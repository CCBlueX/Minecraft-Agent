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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.math.Mth

/**
 * One sprint jump or ledge drop: [run] ticks on the ground, first [approach] off the takeoff and turning to it, then
 * launching (jumping when [jumps]) facing [launch] and pushing in the air along [curve]. On non-jump ticks the player
 * holds a [side] key too, 1 for left, and looks away from it, as both keys push a little harder than one. A short hop
 * lets go of the keys [held] ticks after takeoff.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal data class Hop(
    val run: Int,
    val held: Int,
    val approach: Float,
    val launch: Float,
    val curve: Curve,
    val side: Int,
    val jumps: Boolean = true,
) {

    fun isForward(tick: Int): Boolean = tick - run <= held

    fun isJumping(tick: Int): Boolean = jumps && tick == run

    /**
     * Where the player pushes to in tick [tick].
     */
    fun yRot(tick: Int): Float = when {
        tick < run -> launch + approach * (run - tick) / run
        tick == run -> launch
        else -> launch + curve.yRot(tick - run)
    }

    companion object {
        /**
         * After how many ticks a hop that has not landed is given up.
         */
        const val LONGEST = 40

        /**
         * No hop at all, facing [yRot].
         */
        fun none(yRot: Float): Hop =
            Hop(run = 0, held = 0, approach = 0f, launch = yRot, Curve(0f, 0f), side = 0, jumps = false)
    }
}

/**
 * Where a player pushes to in the air, off the way it jumped: to [from], after [hold] ticks turning to [to] within
 * [ticks].
 *
 * @agent claude-opus-5-6
 */
internal data class Curve(val from: Float, val to: Float, val hold: Int = 0, val ticks: Int = FLIGHT_TICKS) {

    fun yRot(tick: Int): Float = Mth.lerp(((tick - hold).toFloat() / ticks).coerceIn(0f, 1f), from, to)

    companion object {
        const val FLIGHT_TICKS = 11
    }
}
