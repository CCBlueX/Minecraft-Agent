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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.terrain.MotionGrid
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.canFall
import net.ccbluex.agent.world.Input

internal val Input.forwardImpulse: Int
    get() = (if (forward) 1 else 0) - (if (backward) 1 else 0)

internal val Input.strafeImpulse: Int
    get() = (if (left) 1 else 0) - (if (right) 1 else 0)

/**
 * The player after one more tick holding [input], moved as the game moves it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Body.simulateTick(input: Input): PlayerSimulation.Steered {
    val simulated = simulate(SimulatedInput(input), inputYRot)
    simulated.tick()
    return simulated
}

/**
 * A [PlayerMotion] initialized to the body's live player state.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Body.motionState(): PlayerMotion =
    PlayerMotion(MotionGrid(Terrain.live(level)), MotionTraits.capture(player)).also { it.reset(player) }

/**
 * Steps this [PlayerMotion] one tick facing [yRot] with [input].
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.tickInput(yRot: Float, input: Input) {
    tick(yRot, input.forwardImpulse, input.strafeImpulse, input.jump, input.sprint, input.shift)
}

/**
 * Whether one tick holding [input] steps past a ground ledge, using exact simulation when available.
 *
 * @agent gemini-4-neon
 */
internal fun Body.reachesLedge(input: Input): Boolean {
    if (traits.exactSimulation) {
        return simulateTick(input).hasBackedOffEdge
    }
    val state = motionState()
    state.tickInput(inputYRot, input)
    return !state.onGround || state.canFall(0.0, 0.0, PlayerMotion.STEP_HEIGHT.toDouble())
}

/**
 * Eye position after one tick holding [input], using exact simulation when available.
 *
 * @agent gemini-4-neon
 */
internal fun Body.nextEyePosition(input: Input): Vec3 {
    if (traits.exactSimulation) {
        return simulateTick(input).player.eyePosition
    }
    val state = motionState()
    state.tickInput(inputYRot, input)
    return state.position.add(0.0, player.eyeHeight.toDouble(), 0.0)
}

/**
 * Whether holding [input] for up to [maxTicks] lands at height [minY] or above.
 *
 * @agent gemini-4-neon
 */
internal fun Body.landsOnFloor(input: Input, maxTicks: Int, minY: Double): Boolean =
    landingPosition(input, maxTicks, minY) != null

/**
 * Landing position after holding [input] for up to [maxTicks] at height [minY] or above; null if it falls below.
 *
 * @agent gemini-4-neon
 */
internal fun Body.landingPosition(input: Input, maxTicks: Int, minY: Double): Vec3? =
    if (traits.exactSimulation) landingExact(input, maxTicks, minY) else landingMotion(input, maxTicks, minY)

/**
 * @agent gemini-4-neon
 */
private fun Body.landingExact(input: Input, maxTicks: Int, minY: Double): Vec3? {
    val simulated = simulateTick(input)
    repeat(maxTicks) {
        if (simulated.player.onGround()) {
            return simulated.player.position().takeIf { it.y >= minY }
        }
        if (simulated.player.y < minY - 1.0) {
            return null
        }
        simulated.tick()
    }
    return null
}

/**
 * @agent gemini-4-neon
 */
private fun Body.landingMotion(input: Input, maxTicks: Int, minY: Double): Vec3? {
    val state = motionState()
    state.tickInput(inputYRot, input)
    repeat(maxTicks) {
        if (state.onGround) {
            return state.position.takeIf { it.y >= minY }
        }
        if (state.position.y < minY - 1.0) {
            return null
        }
        state.tickInput(inputYRot, input)
    }
    return null
}
