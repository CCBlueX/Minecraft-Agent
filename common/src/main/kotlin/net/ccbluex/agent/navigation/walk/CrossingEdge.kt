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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Bridging
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.landsOnFloor
import net.ccbluex.agent.navigation.motionState
import net.ccbluex.agent.navigation.simulateTick
import net.ccbluex.agent.navigation.tickInput
import net.ccbluex.agent.navigation.withKeys
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.canFall
import net.ccbluex.agent.world.Input
import kotlin.math.abs

/**
 * Edge sneaking, aim nudging and post-reset timing hops used by [Crossing].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class CrossingEdge(
    private val context: NavigationContext,
    private val actions: BlockActions,
    private val targets: BlockTargets,
    private val stride: Stride,
) {

    private val body get() = context.body
    private val player get() = body.player

    private var placed = 0
    private var lastPlacement: PlacedBlock? = null
    private var hopTicks = -1
    private var doubleTapTicks = 0
    private var isHopping = false
    private var nudge: ViewRotation? = null
    private var nudgedFloor: BlockPos? = null

    private data class EdgeStep(
        val offEdge: Boolean,
        val onGround: Boolean,
        val position: Vec3,
        val eyePosition: Vec3,
    )

    val placedCount: Int
        get() = placed

    fun clear() {
        placed = 0
        lastPlacement = null
        hopTicks = -1
        doubleTapTicks = 0
        isHopping = false
        nudge = null
        nudgedFloor = null
    }

    fun resetForBridge() {
        placed = 0
        lastPlacement = actions.placement
        hopTicks = -1
    }

    fun tickDoubleTap() {
        if (doubleTapTicks > 0) doubleTapTicks--
    }

    fun countPlacement(method: Bridging) {
        val placement = actions.placement
        if (placement == null || placement === lastPlacement) {
            return
        }
        lastPlacement = placement
        if (method.hopsOnReset && method.resets(placed)) {
            hopTicks = 0
        }
        placed++
    }

    fun resets(method: Bridging): Boolean = method.resets(placed)

    fun aim(floor: BlockPos, view: ViewRotation): ViewRotation {
        val standing = player.onGround() && stride.moved.lengthSqr() < STILL * STILL
        if (!standing || nudgedFloor != floor) {
            nudge = null
        }
        val held = nudge
        if (held != null) {
            val hits = targets.clicksFrom(player.eyePosition, body.sentRotation, floor)
            if (!isSteady(held) || hits) {
                return held
            }
        } else if (!standing || !isSteady(view) || targets.clicksFrom(player.eyePosition, view, floor)) {
            return view
        }
        nudgedFloor = floor
        nudge = targets.placeableSlot()?.let { targets.planPlacement(floor, it, nearest = true) }?.rotation
        return nudge ?: view
    }

    /** @agent claude-opus-5-6 */
    fun sneaksAtEdge(keys: MovementKeys, step: Step, floor: BlockPos?, method: Bridging): Boolean {
        if (!player.onGround()) {
            return false
        }
        val next = simulateStep(keys.toInput(sprint = doubleTapTicks > 0), step)
        if (!next.offEdge) {
            val stops = floor == null || !method.clicksPastEdge || method.resets(placed)
            val walking = player.deltaMovement.horizontalDistance() > 0.1
            if (stops && walking && next.onGround && step.pastEdge(next.position) > player.bbWidth / 2.0 - 0.05) {
                keys.directionalInput = Input.EMPTY
                doubleTapTicks = DOUBLE_TAP_TICKS
            }
            return false
        }
        val aimed = actions.rotation
        if (floor == null || aimed == null || !method.clicksPastEdge || method.resets(placed)) {
            return true
        }
        val hitsNext = targets.clicksFrom(next.eyePosition, aimed, floor)
        return !(isSteady(aimed) && next.onGround && hitsNext)
    }

    /** @agent claude-opus-5-6 */
    private fun simulateStep(input: Input, step: Step): EdgeStep {
        if (body.traits.exactSimulation) {
            val next = body.simulateTick(input)
            return EdgeStep(
                offEdge = next.hasBackedOffEdge,
                onGround = next.player.onGround(),
                position = next.player.position(),
                eyePosition = next.player.eyePosition,
            )
        }
        val state = body.motionState()
        state.tickInput(body.inputYRot, input)
        val offEdge = !state.onGround ||
            state.canFall(0.0, 0.0, state.traits.stepHeight.toDouble()) ||
            step.pastEdge(state.position) >= state.halfWidth
        return EdgeStep(
            offEdge = offEdge,
            onGround = state.onGround,
            position = state.position,
            eyePosition = state.position.add(0.0, player.eyeHeight.toDouble(), 0.0),
        )
    }

    fun hop(keys: MovementKeys, method: Bridging) {
        if (isHopping) {
            isHopping = !player.onGround()
            if (isHopping) {
                keys.directionalInput = Input.EMPTY
                keys.sneak = false
                return
            }
        }
        if (hopTicks < 0 || !player.onGround()) {
            return
        }
        if (player.deltaMovement.horizontalDistance() > STILL && ++hopTicks <= HOP_WAIT) {
            keys.directionalInput = Input.EMPTY
            keys.sneak = true
            return
        }
        val input = Input.EMPTY.withKeys(jump = true, sneak = false, sprint = false)
        if (body.landsOnFloor(input, HOP_TICKS, player.y - LANDING_MARGIN)) {
            keys.directionalInput = Input.EMPTY
            keys.jump = true
            keys.sneak = false
            isHopping = true
            hopTicks = -1
            context.logger.info("{} hops to reset its timing after block {}", method, placed)
        } else if (++hopTicks > HOP_WAIT) {
            hopTicks = -1
        }
    }

    private fun isSteady(view: ViewRotation): Boolean {
        val sent = body.sentRotation
        return abs(Mth.wrapDegrees(sent.yRot - view.yRot)) < STEADY && abs(sent.xRot - view.xRot) < STEADY
    }

    private companion object {
        const val DOUBLE_TAP_TICKS = 7
        const val STEADY = 1f
        const val STILL = 0.1
        const val HOP_TICKS = 20
        const val HOP_WAIT = 10
        const val LANDING_MARGIN = 0.01
    }
}
