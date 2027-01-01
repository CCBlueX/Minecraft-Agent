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
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * The attributes and effects a player moves by, as the game computes them. [sprintWindow] is how many ticks a second
 * press of the forward key has to start a sprint, 0 for never.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class NativeTraits(
    val walkingSpeed: Float = 0.1f,
    val sprintingSpeed: Float = 0.13000001f,
    val sneakingSpeed: Float = 0.3f,
    val jumpStrength: Float = 0.42f,
    val jumpBoost: Float = 0f,
    val stepHeight: Float = 0.6f,
    val gravity: Double = 0.08,
    val frictionModifier: Float = 1f,
    val airDragModifier: Float = 1f,
    val waterEfficiency: Float = 0f,
    val movementEfficiency: Float = 0f,
    val bounciness: Double = 0.0,
    val scale: Float = 1f,
    val levitation: Int? = null,
    val hasSlowFalling: Boolean = false,
    val hasDolphinsGrace: Boolean = false,
    val hasWeaving: Boolean = false,
    val walksOnPowderSnow: Boolean = false,
    val canSprint: Boolean = true,
    val sprintWindow: Int = 7,
) {
    internal fun write(arena: Arena): MemorySegment =
        arena.allocate(SIZE, NativePlayer.ALIGNMENT).also(::write)

    /**
     * @agent claude-opus-5-6
     */
    internal fun write(to: MemorySegment) {
        to.set(JAVA_DOUBLE, 0, gravity)
        to.set(JAVA_DOUBLE, 8, bounciness)
        floatArrayOf(
            walkingSpeed, sprintingSpeed, sneakingSpeed, jumpStrength, jumpBoost, stepHeight, frictionModifier,
            airDragModifier, waterEfficiency, movementEfficiency, scale,
        ).forEachIndexed { index, value -> to.set(JAVA_FLOAT, 16L + index * Float.SIZE_BYTES, value) }
        to.set(JAVA_INT, 60, levitation ?: 0)
        booleanArrayOf(
            levitation != null, hasSlowFalling, hasDolphinsGrace, hasWeaving, walksOnPowderSnow, canSprint,
        ).forEachIndexed { index, value -> to.set(JAVA_BYTE, 64L + index, if (value) 1 else 0) }
        to.set(JAVA_BYTE, 70, sprintWindow.toByte())
    }

    internal companion object {
        const val SIZE = 72L
    }
}
