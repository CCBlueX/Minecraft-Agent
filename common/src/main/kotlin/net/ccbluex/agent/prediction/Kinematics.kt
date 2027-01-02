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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * All a [PlayerPrediction] goes by.
 *
 * @agent claude-opus-5-6
 */
internal class Kinematics(
    val sample: Sample,
    val momentum: Momentum,
    val staleTicks: Int = 0,
    val jumps: Int = 0,
    val average: Vec3 = Vec3.ZERO,
    val turn: Float = 0f,
    private val isViewFrozen: Boolean = false,
    val stillTicks: Int = 0,
    val isSettled: Boolean = true,
    val isBuilding: Boolean = false,
    val opponentDistance: Double = Double.POSITIVE_INFINITY,
) {
    val pos: Vec3 get() = sample.pos

    val age: Double get() = ageOf(staleTicks)

    private val view: Vec3 = Math.toRadians(sample.yRot.toDouble()).let { Vec3(-sin(it), 0.0, cos(it)) }
    val speed: Double = momentum.delta.horizontalDistance()

    /**
     * 1 for who goes where it looks, -1 for who goes backwards.
     */
    val alignment: Double = if (speed > 0.02) momentum.delta.dot(view) / speed else 1.0

    /**
     * Where it looks, or where it goes when nobody knows.
     */
    val look: Vec3
        get() = if (isViewFrozen && speed > 0.02) {
            momentum.delta.horizontal().scale(1.0 / speed)
        } else {
            view
        }

    /**
     * 1 for who ran straight on for a second, 0 for who is back where it was.
     */
    val steadiness: Double get() = minOf(1.0, average.length() / 0.25)

    /**
     * 1 for who is being hit, 0 for who is too far from everyone to fight.
     */
    val closeness: Double get() = ((7.0 - opponentDistance) / 4.5).coerceIn(0.0, 1.0)

    val isBridging: Boolean
        get() = alignment < -0.25 &&
            (sample.isSneaking || isBuilding || sample.xRot > 48f && alignment < -0.35 && speed > 0.03)

    val isStanding: Boolean
        get() = speed < (if (staleTicks == 2) 0.015 else 0.028) &&
            (sample.onGround || isSettled) &&
            abs(momentum.delta.y) < 0.04 &&
            opponentDistance >= 4.5

    companion object {
        /**
         * @agent gemini-4-neon
         */
        fun ageOf(staleTicks: Int): Double = when {
            staleTicks <= 0 -> 0.0
            staleTicks <= 2 -> 1.0
            else -> 0.5
        }
    }
}
