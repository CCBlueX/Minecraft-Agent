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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.isOverMagma
import net.ccbluex.agent.world.Mechanics
import kotlin.math.roundToInt

/**
 * A player running: moved as [motion], facing [yRot], which it turns by up to [maxTurn] a tick in whole steps of
 * [viewStep], in the next tick by up to [nextTurn].
 *
 * @agent claude-opus-5-6
 */
internal class Runner(
    val motion: PlayerMotion,
    yRot: Float,
    private val viewStep: Float,
    private val maxTurn: Float,
    private var nextTurn: Float = maxTurn,
) {

    var yRot = yRot
        private set

    /**
     * The side key held in the last tick, 1 for left.
     */
    var strafe = 0
        private set

    /**
     * Whether jump was held in the last tick.
     *
     * @agent gemini-4-neon
     */
    var isJumping = false
        private set

    /**
     * Whether sneak was held in the last tick.
     *
     * @agent gemini-4-neon
     */
    var isSneaking = false
        private set

    val prefersStrafe: Boolean
        get() = maxTurn >= 45f

    fun copy(): Runner = Runner(motion.copy(), yRot, viewStep, maxTurn, nextTurn).also {
        it.strafe = strafe
        it.isJumping = isJumping
        it.isSneaking = isSneaking
    }

    /**
     * Copies state from [other] without allocating.
     *
     * @agent gemini-4-neon
     */
    fun copyFrom(other: Runner) {
        motion.copyFrom(other.motion)
        yRot = other.yRot
        strafe = other.strafe
        isJumping = other.isJumping
        isSneaking = other.isSneaking
        nextTurn = other.nextTurn
    }

    /**
     * Makes tick [tick] of [hop].
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun tick(hop: Hop, tick: Int) {
        val isForward = hop.isForward(tick)
        val inSpecial = motion.isOnClimbable || motion.isInWater
        val wantJump = hop.isJumping(tick) || shouldSpecialJump(hop, inSpecial)
        isJumping = wantJump && (motion.onGround || inSpecial)
        isSneaking = shouldSneakOnMagma()
        strafe = if (canStrafe(isForward, isJumping)) hop.side else 0
        advanceMotion(hop.yRot(tick), isForward, isSneaking)
    }

    private fun shouldSpecialJump(hop: Hop, inSpecial: Boolean): Boolean =
        hop.jumps && inSpecial && (!motion.onGround || motion.isInWater)

    private fun shouldSneakOnMagma(): Boolean =
        !isJumping && motion.traits.mechanics != Mechanics.V1_8 && motion.isOverMagma()

    private fun canStrafe(isForward: Boolean, jump: Boolean): Boolean =
        isForward && (!jump || motion.isInWater && motion.waterHeight > 0.4)

    private fun advanceMotion(heading: Float, isForward: Boolean, sneak: Boolean) {
        val turn = Mth.wrapDegrees(heading + strafe * 45f - yRot).coerceIn(-nextTurn, nextTurn)
        nextTurn = maxTurn
        yRot += if (viewStep > 0f) (turn / viewStep).roundToInt() * viewStep else turn
        motion.tick(yRot, if (isForward) 1 else 0, strafe, isJumping, sprint = isForward, sneak = sneak)
    }

    /**
     * Replays one recorded [tick] verbatim so a windowed [Beam] resumes from the exact simulated state.
     *
     * @agent gemini-4-neon
     */
    fun replay(tick: Tick) {
        yRot = tick.yRot
        strafe = tick.strafe
        isJumping = tick.isJumping
        isSneaking = tick.isSneaking
        nextTurn = maxTurn
        motion.tick(
            yRot = tick.yRot,
            forward = tick.forward,
            strafe = tick.strafe,
            jump = tick.isJumping,
            sprint = tick.isForward,
            sneak = tick.isSneaking,
        )
    }

    /**
     * Makes one tick moving towards [heading], using [side] strafe when not jumping, within turn limits and [viewStep].
     *
     * @agent gemini-4-neon
     */
    fun step(heading: Float, isForward: Boolean, side: Int, jump: Boolean, sneak: Boolean = false) {
        isJumping = jump && (motion.onGround || motion.isOnClimbable || motion.isInWater)
        isSneaking = sneak
        strafe = if (isForward && (!isJumping || motion.isInWater && motion.waterHeight > 0.4)) side else 0
        val turn = Mth.wrapDegrees(heading + strafe * 45f - yRot).coerceIn(-nextTurn, nextTurn)
        nextTurn = maxTurn
        yRot += if (viewStep > 0f) (turn / viewStep).roundToInt() * viewStep else turn
        motion.tick(yRot, if (isForward) 1 else 0, strafe, isJumping, sprint = isForward, sneak = sneak)
    }
}
