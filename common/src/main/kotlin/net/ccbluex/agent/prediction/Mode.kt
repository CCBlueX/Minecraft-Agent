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
import net.ccbluex.agent.math.fma

/**
 * One way a player may go on: each tick it holds on to a share [memory] of the keys it pressed so far, and the rest
 * goes [forward] to where it looks. It is off by [deviation] blocks at first, and by [spread] more each tick.
 *
 * @agent claude-opus-5-6
 */
internal class Mode(
    val weight: Double,
    private val memory: Double = 1.0,
    private val forward: Double = 0.0,
    private val deviation: Double = 0.05,
    private val spread: Double = 0.056,
    private val upDeviation: Double = 0.2,
    private val upSpread: Double = 0.026,
    val hops: Boolean = false,
) {
    fun keysAfter(keys: Vec3, look: Vec3): Vec3 = keys.scale(memory).fma((1.0 - memory) * forward, look)

    fun deviationAfter(ticks: Double): Vec3 {
        val ahead = ticks.coerceIn(0.0, Trajectory.TICKS.toDouble())
        val aside = deviation + spread * ahead
        return Vec3(aside, upDeviation + upSpread * ahead, aside)
    }

    private fun weighed(weight: Double, hops: Boolean = false) =
        Mode(weight, memory, forward, deviation, spread, upDeviation, upSpread, hops)

    /**
     * Who sprints holds the key, so only a fight slows it down.
     */
    private fun sprinting(closeness: Double) =
        Mode(weight, memory, 1.0 - 0.3 * closeness, deviation, spread, upDeviation, upSpread, hops)

    companion object {
        private val KEEPS = Mode(weight = 1.0)
        private val GOES_ON = Mode(weight = 1.0, memory = 0.77, forward = 0.7)
        private val STAYS = Mode(weight = 1.0, memory = 0.6, deviation = 0.45, spread = 0.027)

        fun of(kinematics: Kinematics): List<Mode> {
            if (kinematics.isStanding) {
                return listOf(standing(kinematics))
            }
            val steadiness = kinematics.steadiness
            val keeping = if (kinematics.isBridging) 0.7 else 0.05 + 0.25 * steadiness * steadiness
            val staying = (1.0 - keeping) * (0.7 - 0.3 * steadiness)
            val goingOn = 1.0 - keeping - staying
            val goesOn = if (kinematics.sample.isSprinting) GOES_ON.sprinting(kinematics.closeness) else GOES_ON
            val hopping = hopChance(kinematics)
            return listOf(
                KEEPS.weighed(keeping * (1.0 - hopping)),
                KEEPS.weighed(keeping * hopping, hops = true),
                goesOn.weighed(goingOn * (1.0 - hopping)),
                goesOn.weighed(goingOn * hopping, hops = true),
                STAYS.weighed(staying),
            ).filter { it.weight > 0.02 }
        }

        private fun standing(kinematics: Kinematics): Mode {
            val drift = when {
                kinematics.stillTicks >= 24 -> 0.013
                kinematics.stillTicks >= 10 -> 0.017
                else -> 0.023
            }
            return Mode(weight = 1.0, deviation = 0.13, spread = drift, upDeviation = 0.18, upSpread = 0.018)
        }

        private fun hopChance(kinematics: Kinematics): Double {
            val sample = kinematics.sample
            val isHeldBack = kinematics.isBridging || sample.isSneaking || sample.isSlowed || sample.isUsingItem
            return if (isHeldBack) 0.0 else 0.16 + 0.17 * minOf(3, kinematics.jumps)
        }
    }
}
