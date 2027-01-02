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

package net.ccbluex.agent.v26_4_1.fabric

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.math.turned
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.v26_4_1.fabric.mixin.ClientInputAccessor
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Input
import net.minecraft.client.Minecraft
import net.minecraft.client.player.ClientInput
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Mth
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Rotation pacing, camera handover and tick input projection shared by [ClientBody].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class ClientView(turning: Turning) {

    var paced: Turning = Turning.humanPaced(turning)
        private set

    private var pressed: Input? = null
    private var pressedExact = false
    private var pressedYRot = 0f

    var rotation: ViewRotation? = null
        private set
    private var nextRotation: ViewRotation? = null
    private var nextPurpose: LookPurpose? = null
    private var camera: ViewRotation? = null
    private var holdsRotation = false

    val activeRotation: ViewRotation?
        get() = nextRotation ?: rotation

    fun updateTurning(turning: Turning) {
        paced = Turning.humanPaced(turning)
    }

    fun movementYRot(playerYRot: Float): Float = (nextRotation ?: rotation)?.yRot ?: playerYRot

    fun viewStep(minecraft: Minecraft): Float {
        val sensitivity = minecraft.options.sensitivity().get() * 0.6 + 0.2
        return (sensitivity * sensitivity * sensitivity * 8.0 * 0.15).toFloat()
    }

    fun press(input: Input, exact: Boolean, inputYRot: Float) {
        pressed = input
        pressedExact = exact
        pressedYRot = inputYRot
    }

    /**
     * Keeps [activeRotation] until the movement packet of the tick, as the game sends one rotation with both the use of
     * an item and the move.
     *
     * @agent claude-opus-5-6
     */
    fun holdRotation() {
        holdsRotation = true
    }

    /** @agent claude-opus-5-6 */
    fun look(
        player: LocalPlayer,
        rotation: ViewRotation,
        purpose: LookPurpose,
        minecraft: Minecraft,
    ) {
        if (holdsRotation) {
            return
        }
        when (purpose) {
            LookPurpose.VIEW -> {
                player.yRot = rotation.yRot
                player.xRot = rotation.xRot.coerceIn(MIN_X_ROT, MAX_X_ROT)
            }

            LookPurpose.STEER -> {
                val from = this.rotation ?: ViewRotation(player.yRot, player.xRot)
                nextRotation = if (player.isFallFlying) {
                    ViewRotation(
                        from.yRot + Mth.wrapDegrees(rotation.yRot - from.yRot),
                        rotation.xRot.coerceIn(MIN_X_ROT, MAX_X_ROT),
                    )
                } else {
                    pace(from, rotation, purpose, minecraft)
                }
                nextPurpose = purpose
            }

            LookPurpose.MOVEMENT, LookPurpose.AIM -> if (nextPurpose == null || nextPurpose == LookPurpose.MOVEMENT) {
                val from = this.rotation ?: ViewRotation(player.yRot, player.xRot)
                nextRotation = pace(from, rotation, purpose, minecraft)
                nextPurpose = purpose
            }
        }
    }

    /** @agent claude-opus-5-6 */
    fun applyTick(
        player: LocalPlayer,
        input: ClientInput,
        isRotationOverridden: Boolean,
        stayOnGroundSurface: (Input) -> Input,
    ) {
        val minecraft = Minecraft.getInstance()
        val view = ViewRotation(player.yRot, player.xRot)
        val last = this.rotation
        val rotation = nextRotation
            ?: last?.takeIf { holdsRotation }
            ?: last?.let { pace(it, view, LookPurpose.MOVEMENT, minecraft) }
                ?.takeUnless { it.reaches(view, viewStep(minecraft)) }
        holdsRotation = false
        val viewFollows = rotation != null && !isMouseTurning() && !isRotationOverridden
        this.rotation = rotation.takeUnless { viewFollows }
        nextRotation = null
        nextPurpose = null
        if (rotation == null && last != null) {
            alignCamera(player, last.yRot)
        }
        if (rotation != null) {
            if (!viewFollows) {
                camera = view
            }
            player.yRot = rotation.yRot
            player.xRot = rotation.xRot
            if (viewFollows) {
                player.yRotO += ((player.yRot - player.yRotO) / FULL_TURN).roundToInt() * FULL_TURN
            }
        }

        val pressed = pressed
        this.pressed = null
        val rawKeys = when {
            pressed != null -> pressed.turned(pressedYRot, player.yRot)
                .copy(sprint = pressed.sprint || !pressedExact && input.keyPresses.sprint())

            rotation != null -> input.keyPresses.toAgent().turned(view.yRot, player.yRot)
            else -> return
        }
        val keys = stayOnGroundSurface(rawKeys)
        input.keyPresses = keys.toMinecraft()
        (input as ClientInputAccessor).agentSetMoveVector(SimulatedInput(keys).moveVector.toMinecraft())
    }

    fun positionCorrected() {
        rotation = null
        nextRotation = null
        nextPurpose = null
    }

    fun restoreCamera(minecraft: Minecraft) {
        val camera = camera ?: return
        this.camera = null
        minecraft.player?.let {
            it.yRot = camera.yRot
            it.xRot = camera.xRot
        }
    }

    /** @agent claude-opus-5-6 */
    fun release(minecraft: Minecraft) {
        pressed = null
        holdsRotation = false
        restoreCamera(minecraft)
        val last = rotation
        rotation = null
        nextRotation = null
        nextPurpose = null
        val player = minecraft.player
        if (last != null && player != null) {
            alignCamera(player, last.yRot)
        }
    }

    fun pace(from: ViewRotation, to: ViewRotation, purpose: LookPurpose, minecraft: Minecraft): ViewRotation {
        val turned = paced.turn(from, to, purpose)
        val step = viewStep(minecraft)
        val yRot = quantize(Mth.wrapDegrees(turned.yRot - from.yRot), step)
        val xRot = quantize(turned.xRot - from.xRot, step)
        return ViewRotation(from.yRot + yRot, (from.xRot + xRot).coerceIn(MIN_X_ROT, MAX_X_ROT))
    }

    private fun alignCamera(player: LocalPlayer, sentYRot: Float) {
        val turns = ((sentYRot - player.yRot) / FULL_TURN).roundToInt() * FULL_TURN
        player.yRot += turns
        player.yRotO += turns
    }

    private fun ViewRotation.reaches(other: ViewRotation, step: Float): Boolean {
        val tolerance = step / 2f + 1.0E-4f
        return abs(Mth.wrapDegrees(yRot - other.yRot)) <= tolerance && abs(xRot - other.xRot) <= tolerance
    }

    private fun quantize(value: Float, step: Float) =
        if (step > 0f) (value / step).roundToInt() * step else value

    private companion object {
        const val MIN_X_ROT = -90f
        const val MAX_X_ROT = 90f
        const val FULL_TURN = 360f
    }
}
