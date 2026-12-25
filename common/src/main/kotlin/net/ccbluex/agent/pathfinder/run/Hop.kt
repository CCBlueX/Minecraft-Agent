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
 * One sprint jump: [run] ticks on the ground and the jump facing [launch], then the flight turning from [from] to [to].
 * A short one lets go of forward [held] ticks after the jump.
 *
 * @agent claude-opus-5-6
 */
internal class Hop(
    val run: Int,
    val held: Int,
    private val launch: Float,
    private val from: Float,
    private val to: Float,
) {

    fun isForward(tick: Int): Boolean = tick - run <= held

    fun isJumping(tick: Int): Boolean = tick == run

    fun yRot(tick: Int): Float =
        if (tick <= run) launch else Mth.lerp(minOf((tick - run).toFloat() / FLIGHT_TICKS, 1f), from, to)

    fun changed(run: Int, held: Int, launch: Float, from: Float, to: Float): Hop =
        Hop(run, held, this.launch + launch, this.from + from, this.to + to)

    companion object {
        const val FLIGHT_TICKS = 11

        /**
         * After how many ticks a hop that has not landed is given up.
         */
        const val LONGEST = 40
    }
}
