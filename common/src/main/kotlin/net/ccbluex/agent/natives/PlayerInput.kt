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

package net.ccbluex.agent.natives

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.forwardImpulse
import net.ccbluex.agent.math.strafeImpulse
import net.ccbluex.agent.world.Input
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_FLOAT

/**
 * When a player stops at a ledge, in the library's order.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class LedgeStop { SNEAKING, ALWAYS, NEVER }

/**
 * The keys a simulated player holds for one tick, and where it looks.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class PlayerInput(
    val keys: Input,
    val yRot: Float,
    val xRot: Float = 0f,
    val ledgeStop: LedgeStop = LedgeStop.SNEAKING,
) {
    internal fun write(to: MemorySegment, offset: Long) {
        to.set(JAVA_FLOAT, offset, yRot)
        to.set(JAVA_FLOAT, offset + 4, xRot)
        to.set(JAVA_BYTE, offset + 8, keys.forwardImpulse.toByte())
        to.set(JAVA_BYTE, offset + 9, keys.strafeImpulse.toByte())
        to.set(JAVA_BYTE, offset + 10, if (keys.jump) 1 else 0)
        to.set(JAVA_BYTE, offset + 11, if (keys.shift) 1 else 0)
        to.set(JAVA_BYTE, offset + 12, if (keys.sprint) 1 else 0)
        to.set(JAVA_BYTE, offset + 13, ledgeStop.ordinal.toByte())
    }

    internal companion object {
        const val SIZE = 16L

        fun read(from: MemorySegment, offset: Long): PlayerInput {
            val number = { at: Long -> from.get(JAVA_BYTE, offset + at).toInt() }
            return PlayerInput(
                Input(
                    forward = number(8) > 0, backward = number(8) < 0, left = number(9) > 0, right = number(9) < 0,
                    jump = number(10) != 0, shift = number(11) != 0, sprint = number(12) != 0,
                ),
                yRot = from.get(JAVA_FLOAT, offset),
                xRot = from.get(JAVA_FLOAT, offset + 4),
                ledgeStop = LedgeStop.entries[number(13)],
            )
        }
    }
}
