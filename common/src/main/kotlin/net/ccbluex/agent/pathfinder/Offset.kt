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
package net.ccbluex.agent.pathfinder

import net.ccbluex.agent.math.Mth
import kotlin.math.sqrt

/**
 * A block [x] and [z] away from another, its middle [distance] from the middle of that one; [sideX] and [sideZ] are a
 * step of one block to the side of the way there.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal class Offset(val x: Int, val z: Int) {

    val distance = sqrt((x * x + z * z).toDouble())
    val sideX = z / distance
    val sideZ = -x / distance

    companion object {
        /**
         * The blocks up to [reach] away, nearest first.
         */
        fun within(reach: Double): List<Offset> {
            val range = -Mth.floor(reach)..Mth.floor(reach)
            return range.flatMap { x -> range.map { z -> Offset(x, z) } }
                .filter { it.distance > 0.0 && it.distance <= reach }.sortedBy(Offset::distance)
        }
    }
}
