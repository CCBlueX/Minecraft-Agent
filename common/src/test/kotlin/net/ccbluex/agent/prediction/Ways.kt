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
 * One way a player may go: [step] a tick, and [deviation] blocks off that at most times.
 */
internal class Way(val weight: Double, val step: Vec3, val deviation: Double = 0.2)

/**
 * A player who was at [origin] [age] ticks ago and went one of some [ways] from there.
 */
internal class Ways(
    override val origin: Vec3,
    private vararg val ways: Way,
    override val age: Int = 0,
    override val staleTicks: Int = 0,
) : Mixture {
    override val modeCount = ways.size

    override fun weight(mode: Int) = ways[mode].weight
    override fun offsetAt(ticks: Double): Vec3 = ways.maxBy { it.weight }.step.scale(ticks)
    override fun offsetAt(mode: Int, ticks: Double): Vec3 = ways[mode].step.scale(ticks)
    override fun deviationAt(mode: Int, ticks: Double) = ways[mode].deviation.let { Vec3(it, it, it) }
    override fun correlationAt(mode: Int, ticks: Double) = 0.0
}
