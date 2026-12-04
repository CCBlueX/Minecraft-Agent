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

package net.ccbluex.agent.navigation

import java.util.Random

/**
 * How far a person's look strays from where they head: a few degrees to one side and up or down, eased over to a new
 * offset every second or few. Without it a walk along a straight way holds its yaw exactly on the axis, which no hand
 * does.
 *
 * @agent claude-opus-5-5
 */
internal class Gaze(private val random: Random) {

    var yRot = 0f
        private set

    var xRot = 0f
        private set

    private var wantedYRot = 0f
    private var wantedXRot = 0f
    private var holdTicks = 0

    /**
     * Once per tick.
     */
    fun tick() {
        if (--holdTicks <= 0) {
            wantedYRot = offset(MAX_Y_ROT)
            wantedXRot = offset(MAX_X_ROT)
            holdTicks = MIN_HOLD_TICKS + random.nextInt(HOLD_SPREAD_TICKS)
        }
        yRot += (wantedYRot - yRot) * EASING
        xRot += (wantedXRot - xRot) * EASING
    }

    /**
     * At least a fraction of a degree to either side, at most [max].
     */
    private fun offset(max: Float): Float {
        val size = MIN_OFFSET + random.nextFloat() * (max - MIN_OFFSET)
        return if (random.nextBoolean()) size else -size
    }

    companion object {
        const val MAX_Y_ROT = 2.5f
        const val MAX_X_ROT = 3f
        private const val MIN_OFFSET = 0.4f
        private const val MIN_HOLD_TICKS = 20
        private const val HOLD_SPREAD_TICKS = 60
        private const val EASING = 0.08f
    }
}
