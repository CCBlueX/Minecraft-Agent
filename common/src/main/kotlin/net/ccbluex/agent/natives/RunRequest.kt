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
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Vec3
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * Where a run ends: once the player touches [Inside.bounds], or its feet come [Near.radius] close.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public sealed interface RunFinish {
    @InternalAgentApi
    public data class Inside(val bounds: AABB) : RunFinish

    @InternalAgentApi
    public data class Near(val center: Vec3, val radius: Double) : RunFinish
}

/**
 * How far a run may turn the view in a tick, [first] in its first one, in degrees. [step] is the smallest turn of the
 * mouse, 0 for any.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class RunTurning(val most: Float = 180f, val first: Float = most, val step: Float = 0f)

/**
 * What a run may use, and how much health its falls may cost.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class RunMoves(
    val canJump: Boolean = true,
    val canSwim: Boolean = true,
    val canClimb: Boolean = true,
    val canBounce: Boolean = true,
    val maxDamage: Int = 0,
)

/**
 * What a run has to do: from [start], looking to [yRot], to [finish], where it must be able to stop if [mustStop].
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class RunRequest(
    val start: PlayerState,
    val finish: RunFinish,
    val yRot: Float = 0f,
    val mustStop: Boolean = false,
    val turning: RunTurning = RunTurning(),
    val moves: RunMoves = RunMoves(),
) {
    internal fun write(arena: Arena): MemorySegment {
        val to = arena.allocate(SIZE, PlayerState.ALIGNMENT)
        to.copyFrom(start.segment.asSlice(0, PlayerState.SIZE))
        when (finish) {
            is RunFinish.Inside -> with(finish.bounds) {
                doubleArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
            }.forEachIndexed { index, value -> to.set(JAVA_DOUBLE, BOUNDS + index * Double.SIZE_BYTES, value) }
            is RunFinish.Near -> with(finish) {
                doubleArrayOf(center.x, center.y, center.z, radius)
            }.forEachIndexed { index, value -> to.set(JAVA_DOUBLE, CENTER + index * Double.SIZE_BYTES, value) }
        }
        floatArrayOf(yRot, turning.most, turning.first, turning.step).forEachIndexed { index, value ->
            to.set(JAVA_FLOAT, TURNING + index * Float.SIZE_BYTES, value)
        }
        to.set(JAVA_INT, DAMAGE, moves.maxDamage)
        booleanArrayOf(
            finish is RunFinish.Near, mustStop, moves.canJump, moves.canSwim, moves.canClimb, moves.canBounce,
        ).forEachIndexed { index, value -> to.set(JAVA_BYTE, FLAGS + index, if (value) 1 else 0) }
        return to
    }

    private companion object {
        const val BOUNDS = PlayerState.SIZE
        const val CENTER = BOUNDS + 48
        const val TURNING = CENTER + 32
        const val DAMAGE = TURNING + 16
        const val FLAGS = DAMAGE + 4
        const val SIZE = 208L
    }
}
