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
import net.ccbluex.agent.simulation.PlayerMotion
import kotlin.math.roundToInt

/**
 * A player running: moved as [motion], facing [yRot], which it turns in whole steps of [viewStep], in the next tick by
 * up to [nextTurn].
 *
 * @agent claude-opus-5-6
 */
internal class Runner(
    val motion: PlayerMotion,
    yRot: Float,
    private val viewStep: Float,
    private var nextTurn: Float = MAX_TURN,
) {

    var yRot = yRot
        private set

    fun copy(): Runner = Runner(motion.copy(), yRot, viewStep, nextTurn)

    /**
     * Makes tick [tick] of [hop], turning no further than a hand does in a tick.
     */
    fun tick(hop: Hop, tick: Int) {
        val turn = Mth.wrapDegrees(hop.yRot(tick) - yRot).coerceIn(-nextTurn, nextTurn)
        nextTurn = MAX_TURN
        yRot += if (viewStep > 0f) (turn / viewStep).roundToInt() * viewStep else turn
        val isForward = hop.isForward(tick)
        motion.tick(yRot, if (isForward) 1 else 0, 0, hop.isJumping(tick), sprint = isForward)
    }

    private companion object {
        const val MAX_TURN = 40f
    }
}
