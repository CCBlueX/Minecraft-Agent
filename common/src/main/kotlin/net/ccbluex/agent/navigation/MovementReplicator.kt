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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.world.Input

/**
 * Replicates a video-mapped [MovementTrace] tick by tick through a [Body], applying each tick's
 * yaw/pitch deltas relative to the starting view and pressing the exact inferred movement keys.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public class MovementReplicator(
    private val trace: MovementTrace,
    private val turning: Turning = Turning.instant(),
) {

    public var index: Int = 0
        private set

    public val isFinished: Boolean
        get() = index >= trace.steps.size

    public var executedJumps: Int = 0
        private set

    public var executedHeadhitters: Int = 0
        private set

    private var targetYaw = Float.NaN
    private var targetPitch = Float.NaN

    /**
     * Resets playback to the first step of [trace].
     */
    public fun reset() {
        index = 0
        executedJumps = 0
        executedHeadhitters = 0
        targetYaw = Float.NaN
        targetPitch = Float.NaN
    }

    /**
     * Applies one tick of [trace] to [body]; returns `false` once playback has finished.
     */
    public fun tick(body: Body): Boolean {
        val step = trace.steps.getOrNull(index) ?: run {
            body.press(Input.EMPTY, exact = true)
            return false
        }

        val current = ViewRotation(body.player.yRot, body.player.xRot)
        if (targetYaw.isNaN()) {
            targetYaw = current.yRot
            targetPitch = current.xRot
        }
        targetYaw += step.yawDelta
        targetPitch = (targetPitch + step.pitchDelta).coerceIn(-MAX_PITCH, MAX_PITCH)

        val nextView = turning.turn(current, ViewRotation(targetYaw, targetPitch), LookPurpose.MOVEMENT)
        body.look(nextView, LookPurpose.MOVEMENT)

        val input = Input(
            forward = step.forward > 0,
            backward = step.forward < 0,
            left = step.strafe > 0,
            right = step.strafe < 0,
            jump = step.jump,
            shift = step.sneak,
            sprint = step.sprint,
        )
        body.press(input, exact = true)

        if (step.jump) {
            executedJumps++
            if (step.event == "headhitter") {
                executedHeadhitters++
            }
        }
        index++
        return true
    }

    private companion object {
        const val MAX_PITCH = 90f
    }
}
