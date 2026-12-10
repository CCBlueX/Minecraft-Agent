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

import net.ccbluex.agent.pathfinder.walk.LeapInput
import net.ccbluex.agent.simulation.PlayerMotion

private const val BRAKE_TICKS = 10
private const val BRAKE_LOOKAHEAD = 3
private const val BRAKE_SPEED = 0.1
private const val MAX_STEP_DOWN = 0.6
private const val STEP_DOWN_TICKS = 5

/**
 * Fallback keys when [AssistedJump] has no landing target: brakes before small blocks after landing,
 * and walks smoothly down shallow step-downs instead of jumping off them.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun untargetedJumpKeys(
    state: PlayerMotion,
    yRot: Float,
    keys: LeapInput,
    ticksSinceLanding: Int,
): LeapInput? {
    val probe = state.copy()
    var leaves = -1
    var lands = false
    for (tick in 0 until STEP_DOWN_TICKS) {
        probe.tick(yRot, keys.forward, keys.strafe, jump = false, sprint = state.isSprinting)
        if (!probe.onGround && leaves < 0) {
            leaves = tick
        } else if (probe.onGround && leaves >= 0) {
            lands = true
            break
        }
    }

    val brakes = ticksSinceLanding < BRAKE_TICKS && leaves in 0 until BRAKE_LOOKAHEAD &&
        state.horizontalSpeed > BRAKE_SPEED
    val drop = state.y - probe.y
    return when {
        brakes -> LeapInput(-1, 0, jump = keys.jump, sprint = false)
        leaves == 0 && lands && state.deltaY <= 0.0 && drop > 0.0 && drop <= MAX_STEP_DOWN ->
            LeapInput(keys.forward, keys.strafe, jump = false, sprint = keys.sprint)
        else -> null
    }
}
