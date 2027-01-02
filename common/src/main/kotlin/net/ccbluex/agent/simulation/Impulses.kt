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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.PlayerMotion.Companion.INPUT_FRICTION
import kotlin.math.abs

/**
 * LocalPlayer.modifyInput and Entity.getInputVector: where the keys push a player whose item in use and whose pose
 * slow it, stretched to the unit square in the game's order of float operations.
 *
 * @agent claude-opus-5-6
 */
internal class Impulses(private val itemSpeed: Float, private val slowdown: Float) {

    private val ofKeys = List(9) { push(it / 3 - 1, it % 3 - 1) }

    operator fun get(forward: Int, strafe: Int): Vec3 = ofKeys[(forward + 1) * 3 + strafe + 1]

    private fun push(forward: Int, strafe: Int): Vec3 {
        if (forward == 0 && strafe == 0) {
            return Vec3.ZERO
        }
        val pressed = Mth.sqrt((strafe * strafe + forward * forward).toFloat())
        val inputX = strafe / pressed * INPUT_FRICTION * itemSpeed * slowdown
        val inputZ = forward / pressed * INPUT_FRICTION * itemSpeed * slowdown
        val length = Mth.sqrt(inputX * inputX + inputZ * inputZ)
        if (length == 0f) {
            return Vec3.ZERO
        }
        val unitX = inputX * (1f / length)
        val unitZ = inputZ * (1f / length)
        val tan = minOf(abs(unitX), abs(unitZ)) / maxOf(abs(unitX), abs(unitZ))
        val stretched = minOf(length * Mth.sqrt(1f + tan * tan), 1f)
        val push = Vec3((unitX * stretched).toDouble(), 0.0, (unitZ * stretched).toDouble())
        return if (push.lengthSqr() > 1.0) push.normalize() else push
    }
}
