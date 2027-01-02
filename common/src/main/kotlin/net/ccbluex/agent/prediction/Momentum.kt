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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.SPRINT_FACTOR
import net.ccbluex.agent.simulation.frictionInfluencedSpeed
import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.abs

/**
 * How far a player moves a tick, [Vec3.y] in the next one, which way its [keys] push it, 1 long for who sprints, and
 * the share of it that the ground below leaves, its [drag].
 *
 * @agent claude-opus-5-6
 */
internal class Momentum(
    val delta: Vec3 = Vec3.ZERO,
    val keys: Vec3 = Vec3.ZERO,
    val drag: Double = drag(onGround = true, PlayerMotion.PLAIN_FRICTION),
    private val rise: Double = 0.0,
    private val lateTicks: Int = 0,
    private val lastGap: Int = 0,
) {

    /**
     * What some ticks make of a velocity: the share that is left, the blocks a tick and the blocks of both it and keys.
     */
    private class Steps(
        val kept: Double,
        val carried: Double,
        val gained: Double,
        val pushed: Double,
        val drag: Double,
    )

    fun fading(share: Double) =
        Momentum(delta.multiply(share, 1.0, share), keys.scale(share), drag, rise, lateTicks, lastGap)

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun after(from: Sample, to: Sample): Momentum {
        val way = to.pos.subtract(from.pos)
        val gap = to.tick - from.tick
        val isLate = gap > MAX_TICKS
        val isRounded = isRounded(from.pos) && isRounded(to.pos)
        val isRemote = isRounded || from.isClientSide && to.isClientSide
        val isEven = gap == lastGap && lateTicks == 0
        val moved = if (isRemote && !isLate && !isEven && speed > 0.08) ticksMoved(from, to) else gap
        val ticks = when {
            !isLate -> moved
            isRemote -> SERVER_INTERVAL
            else -> 1
        }
        val start = if (isLate) Vec3.ZERO else delta.horizontal()
        val steps = steps(ticks, from, to)
        val pushes = way.horizontal().fma(-steps.carried, start).scale(1.0 / steps.pushed)
        val keys = keys(pushes, steps.pushed, isRounded)
        val rest = way.horizontal().fma(-steps.carried, start).fma(-steps.pushed, keys)
        val velocity = start.scale(steps.kept).fma(steps.gained, keys).fma(1.0 / ticks, rest)
        return Momentum(
            delta = velocity.add(0.0, fallAfter(way.y, ticks, to.onGround), 0.0),
            keys = keys,
            drag = steps.drag,
            rise = way.y,
            lateTicks = lateTicks + gap - moved,
            lastGap = gap,
        )
    }

    private val speed: Double get() = delta.horizontalDistance()

    private fun steps(ticks: Int, from: Sample, to: Sample): Steps {
        var drag = this.drag
        var kept = 1.0
        var carried = 0.0
        var gained = 0.0
        var pushed = 0.0
        repeat(ticks) { tick ->
            val onGround = from.onGround && (tick == 0 || to.onGround)
            kept *= drag
            carried += kept
            gained = gained * drag + push(onGround, from.friction)
            pushed += gained
            drag = drag(onGround, from.friction)
        }
        return Steps(kept, carried, gained, pushed, drag)
    }

    /**
     * How many ticks it moved between two positions. The network holds some back and sends the next ones sooner, so it
     * is one more or less than passed when that fits the way better.
     */
    private fun ticksMoved(from: Sample, to: Sample): Int {
        val way = to.pos.subtract(from.pos)
        val gap = to.tick - from.tick
        val isInAir = !from.onGround && !to.onGround
        return listOf(gap, gap - 1, gap + 1).filter { it >= 1 && abs(lateTicks + gap - it) <= 1 }.minBy { ticks ->
            val steps = steps(ticks, from, to)
            val rise = if (isInAir) generateSequence(delta.y, ::fall).take(ticks).sum() else way.y
            val expected = delta.horizontal().scale(steps.carried).fma(steps.pushed, keys).add(0.0, rise, 0.0)
            expected.distanceToSqr(way) + if (ticks == gap) 0.0 else 0.01
        }
    }

    private fun keys(pushes: Vec3, pushed: Double, isRounded: Boolean): Vec3 {
        if (pushes.length() > MAX_PUSH) {
            return keys
        }
        val certainty = pushed * pushed * KEYS_VARIANCE
        val trust = if (isRounded) certainty / (certainty + ROUNDING_VARIANCE) else 1.0
        return keys.lerp(pushes, trust)
    }

    private fun fallAfter(rise: Double, ticks: Int, onGround: Boolean): Double = when {
        onGround && abs(rise) < 0.04 -> 0.0
        this.rise <= 0.04 && rise > 0.22 -> afterJump(rise, ticks)
        else -> afterFall(rise, ticks)
    }

    companion object {
        private const val AIR_DRAG = LivingEntity.BASE_HORIZONTAL_AIR_DRAG.toDouble()
        private const val VERTICAL_DRAG = LivingEntity.BASE_VERTICAL_AIR_DRAG.toDouble()
        private const val GRAVITY = LivingEntity.DEFAULT_BASE_GRAVITY
        private const val MAX_TICKS = 3

        /**
         * The server sends where a player is every second tick.
         */
        private const val SERVER_INTERVAL = 2
        private const val MAX_PUSH = 1.8
        private const val KEYS_VARIANCE = 0.3
        private const val ROUNDING_VARIANCE = 1.6E-3

        fun drag(onGround: Boolean, friction: Float): Double = if (onGround) AIR_DRAG * friction else AIR_DRAG

        fun push(onGround: Boolean, friction: Float): Double {
            val speed = if (onGround) {
                frictionInfluencedSpeed(MotionTraits.DEFAULT.walkingSpeed * SPRINT_FACTOR, friction)
            } else {
                PlayerMotion.SPRINT_AIR_SPEED
            }
            return (speed * PlayerMotion.INPUT_FRICTION).toDouble()
        }

        private fun isRounded(pos: Vec3) = isRounded(pos.x * 32.0) && isRounded(pos.z * 32.0)

        private fun isRounded(value: Double) = value == Mth.floor(value).toDouble()

        /**
         * From LiquidBounce: [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L27-L221)
         */
        private fun afterJump(rise: Double, ticks: Int): Double {
            val jump = LivingEntity.BASE_JUMP_POWER.toDouble()
            val afterOne = fall(jump)
            val afterTwo = fall(afterOne)
            return when (ticks) {
                1 -> fall(rise)
                2 -> if (abs(rise - jump) < abs(rise - (jump + afterOne))) afterOne else afterTwo
                3 -> when {
                    rise < 0.58 -> afterOne
                    rise < 0.88 -> afterTwo
                    else -> fall(afterTwo)
                }
                else -> rise / ticks
            }
        }

        /**
         * From LiquidBounce: [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L27-L221)
         */
        private fun afterFall(rise: Double, ticks: Int): Double = when (ticks) {
            1 -> fall(rise)
            2 -> fall(fall((rise + GRAVITY * VERTICAL_DRAG) / (1.0 + VERTICAL_DRAG)))
            3 -> {
                val drags = VERTICAL_DRAG + VERTICAL_DRAG * VERTICAL_DRAG
                fall(fall(fall((rise + GRAVITY * (VERTICAL_DRAG + drags)) / (1.0 + drags))))
            }
            else -> rise / ticks
        }

        fun fall(velocity: Double): Double = (velocity - GRAVITY) * VERTICAL_DRAG
    }
}
