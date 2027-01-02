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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.math.right
import net.ccbluex.agent.prediction.Trajectory
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Entity
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * An arrow that leaves a [shooter], its eyes at [eye] then, along a view still to be found. It starts at [source] with
 * the speed of [shot], and the server adds the [movement] of the shooter and counts hits by its [mechanics].
 *
 * From LiquidBounce: [AutoBowAiBallistics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallistics.kt#L33-L152)
 */
internal class Launch(
    val level: Level,
    val shooter: Entity,
    val eye: Vec3,
    val source: Vec3,
    private val shot: Shot,
    private val mechanics: Mechanics,
    private val movement: Vec3 = Vec3.ZERO,
) {

    private fun spreadAt(ticks: Double): Double = shot.reach(ticks) * shot.speed * 0.0172275 / sqrt(6.0)

    private fun velocity(flight: Flight): Vec3 = flight.rotation.viewVector.scale(shot.speed).add(movement)

    fun arrivalOf(flight: Flight): Vec3 = source.add(shot.offsetAfter(flight.ticks, velocity(flight)))

    /**
     * @agent claude-opus-5-6
     */
    fun hitMap(target: AimTarget, flight: Flight) = HitMap(
        direction = shot.velocityAfter(flight.ticks, velocity(flight)).normalize(),
        places = target.placesAfter(flight.ticks),
        height = target.height,
        halfWidth = target.halfWidth,
        margin = marginAfter(flight.ticks, mechanics),
        spread = spreadAt(flight.ticks),
    )

    /**
     * The flattest flight to what is at [point] now and moves by [motion] a tick, null when it is out of reach.
     *
     * From LiquidBounce: [AutoBowArrowSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowSolver.kt#L180-L262)
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun flightTo(point: Vec3, motion: Vec3 = Vec3.ZERO): Flight? {
        if (!point.x.isFinite() || !point.y.isFinite() || !point.z.isFinite()) {
            return null
        }
        var early = 0.1
        var late = 0.5
        while (neededVelocity(point, motion, late).length() > shot.speed) {
            early = late
            late = if (late < 1.0) 2.0 else late + 1.0
            if (late > Trajectory.TICKS) {
                return null
            }
        }
        repeat(18) {
            val middle = 0.5 * (early + late)
            if (neededVelocity(point, motion, middle).length() > shot.speed) {
                early = middle
            } else {
                late = middle
            }
        }
        val ticks = 0.5 * (early + late)
        val velocity = neededVelocity(point, motion, ticks)
        val rotation = ViewRotation.fromVector(velocity)
        return Flight(rotation, ticks).takeIf {
            abs(velocity.length() / shot.speed - 1.0) in 0.0..0.05 &&
                rotation.yRot.isFinite() && rotation.xRot.isFinite()
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    private fun neededVelocity(point: Vec3, motion: Vec3, ticks: Double): Vec3 =
        shot.velocityFor(point.fma(ticks, motion).subtract(source), ticks).subtract(movement)

    /**
     * Whether an arrow on this [flight] gets through: 0 when a block is in its way, else more the more sides are free
     * as far as arrows spread, up to 1. [below] is how much room it needs under it from the second tick on.
     *
     * From LiquidBounce: [AutoBowArrowClearance.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowClearance.kt#L70-L164)
     */
    fun clearance(flight: Flight, below: Double = 0.12): Double {
        var velocity = shot.start(velocity(flight))
        val right = velocity.right()
        val ticks = ceil(flight.ticks).toInt().coerceIn(1, Trajectory.TICKS)
        val sides = BooleanArray(4) { true }
        var from = source
        for (tick in 1..ticks) {
            val to = from.fma((flight.ticks - (tick - 1)).coerceIn(0.1, 1.0), velocity)
            if (!isClear(from, to)) {
                return 0.0
            }
            if (tick >= 2) {
                val spread = if (tick >= 5) minOf(0.19, 0.011 * tick) else 0.0
                val beside = right.scale(maxOf(0.06, spread))
                sides[0] = sides[0] && isClear(from, to, Vec3(0.0, -maxOf(below, spread), 0.0))
                sides[1] = sides[1] && isClear(from, to, Vec3(0.0, maxOf(0.08, spread), 0.0))
                sides[2] = sides[2] && isClear(from, to, beside)
                sides[3] = sides[3] && isClear(from, to, beside.reverse())
            }
            from = to
            velocity = shot.slow(velocity)
        }
        return 0.36 + 0.16 * sides.count { it }
    }

    private fun isClear(from: Vec3, to: Vec3, aside: Vec3): Boolean = isClear(from.add(aside), to.add(aside))

    private fun isClear(from: Vec3, to: Vec3): Boolean =
        level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, shooter)).type == HitResult.Type.MISS

    fun isVisible(point: Vec3): Boolean = isClear(eye, point)

    companion object {
        /**
         * The [clearance] of a flight with all sides free.
         */
        const val WIDE = 0.99

        /**
         * Where something shot from [eye] along [direction] starts: a little below, on 1.8 to the right as well.
         */
        fun sourceOf(eye: Vec3, direction: Vec3, mechanics: Mechanics): Vec3 {
            val below = eye.subtract(0.0, 0.1, 0.0)
            return if (mechanics == Mechanics.V1_8) below.fma(0.16, direction.right()) else below
        }

        /**
         * How much bigger than its box something is to an arrow after [ticks].
         */
        fun marginAfter(ticks: Double, mechanics: Mechanics): Double =
            if (mechanics == Mechanics.V1_8) 0.3 else ((ticks - 2.0) / 20.0).coerceIn(0.0, 0.3)
    }
}

/**
 * An arrow shot along [rotation] that arrives after [ticks].
 */
internal class Flight(val rotation: ViewRotation, val ticks: Double)
