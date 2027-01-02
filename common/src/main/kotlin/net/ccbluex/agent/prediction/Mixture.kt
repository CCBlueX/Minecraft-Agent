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

/**
 * Where a player goes next as something outside this library sees it, such as a neural network: several modes, each as
 * likely as its weight and off by about its deviation. Their offsets start where the player was when that was asked,
 * and their ticks count from then.
 */
public interface Mixture {

    /**
     * Where the player was then, as the server had sent it.
     */
    public val origin: Vec3

    /**
     * Ticks since then.
     */
    public val age: Int

    /**
     * Ticks the server has not sent a new position of the player for. Asked for only when this library does not see the
     * player itself.
     */
    public val staleTicks: Int

    /**
     * Modes are numbered from 0 to one below this.
     */
    public val modeCount: Int

    /**
     * How likely [mode] is against the others.
     */
    public fun weight(mode: Int): Double

    /**
     * How far from [origin] the player is after [ticks] in [mode].
     */
    public fun offsetAt(mode: Int, ticks: Double): Vec3

    /**
     * How many blocks it may be off from there along each axis, as the deviation of a normal distribution.
     */
    public fun deviationAt(mode: Int, ticks: Double): Vec3

    /**
     * How much x and z are off together, from -1 to 1.
     */
    public fun correlationAt(mode: Int, ticks: Double): Double

    /**
     * How far from [origin] the player is after [ticks] when only one place is asked for.
     */
    public fun offsetAt(ticks: Double): Vec3
}

/**
 * @agent gemini-4-neon
 */
internal fun Mixture.hasModes(): Boolean {
    if (modeCount <= 0) {
        return false
    }
    var sum = 0.0
    for (mode in 0 until modeCount) {
        val weight = weight(mode)
        if (!weight.isFinite() || weight < 0.0) {
            return false
        }
        sum += weight
    }
    return sum.isFinite() && sum > 0.0
}
