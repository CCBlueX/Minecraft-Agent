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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.math.yRot

private const val PURSUIT_AHEAD = 2.0

/**
 * A straight bridge crossing; the walk aims [PURSUIT_AHEAD] along it, which pulls a drift back gently.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L344-L356)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class BridgeLine(val from: Vec3, val to: Vec3) {
    private val length = from.horizontalDistanceTo(to)
    private val dx = if (length > 0.0) (to.x - from.x) / length else 0.0
    private val dz = if (length > 0.0) (to.z - from.z) / length else 0.0

    val heading: Float
        get() = to.subtract(from).yRot

    fun aimFrom(position: Vec3): Vec3 {
        val along = (position.x - from.x) * dx + (position.z - from.z) * dz
        val ahead = (along + PURSUIT_AHEAD).coerceIn(0.0, length)
        return Vec3(from.x + dx * ahead, to.y, from.z + dz * ahead)
    }
}
