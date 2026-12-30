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
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A [shot] that leaves a [shooter] in [delay] ticks, its eyes at [eye] then, along a view still to be found.
 *
 * From LiquidBounce: [AutoBowAiBallistics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallistics.kt#L33-L152)
 */
internal class Launch(
    val level: Level,
    val shooter: Entity,
    val eye: Vec3,
    val shot: Shot,
    val delay: Int = 0,
) {

    /**
     * Arrows start a little below the eyes.
     */
    val source: Vec3 = eye.subtract(0.0, 0.1, 0.0)

    /**
     * How far arrows spread to each side after [ticks], as the deviation the game's randomness gives them.
     *
     * From LiquidBounce: [AutoBowAiBallistics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallistics.kt#L161-L164)
     */
    fun spreadAt(ticks: Double): Double = SimulatedArrow.reach(ticks) * shot.speed * 0.0070331

    private fun velocity(flight: Flight): Vec3 =
        Vec3.directionFromRotation(flight.rotation.xRot, flight.rotation.yRot).scale(shot.speed).add(shot.movement)

    /**
     * Where the arrow is at the end of its [flight].
     */
    fun arrivalOf(flight: Flight): Vec3 = source.add(SimulatedArrow.offsetAfter(flight.ticks, velocity(flight)))

    /**
     * The way the arrow flies at the end of its [flight], as a unit vector.
     */
    fun impactOf(flight: Flight): Vec3 = SimulatedArrow.velocityAfter(flight.ticks, velocity(flight)).normalize()

    /**
     * The flattest flight to something that is at [pointAt] after as many ticks, null when it is out of reach.
     *
     * From LiquidBounce: [AutoBowArrowSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowSolver.kt#L180-L262)
     */
    inline fun flightTo(pointAt: (ticks: Double) -> Vec3): Flight? {
        if (shot.speed < 0.1) {
            return null
        }
        var early = 0.1
        var late = 0.5
        while (neededSpeed(pointAt(late), late) > shot.speed) {
            early = late
            late = if (late < 1.0) 2.0 else late + 1.0
            if (late > MAX_TICKS) {
                return null
            }
        }
        repeat(18) {
            val middle = 0.5 * (early + late)
            if (neededSpeed(pointAt(middle), middle) > shot.speed) {
                early = middle
            } else {
                late = middle
            }
        }
        val ticks = 0.5 * (early + late)
        val velocity = neededVelocity(pointAt(ticks), ticks)
        if (abs(velocity.length() / shot.speed - 1.0) > 0.05) {
            return null
        }
        return Flight(ViewRotation.fromVector(velocity), ticks)
    }

    fun neededSpeed(point: Vec3, ticks: Double): Double = neededVelocity(point, ticks).length()

    /**
     * The velocity the bow has to give an arrow that is at [point] after [ticks].
     */
    private fun neededVelocity(point: Vec3, ticks: Double): Vec3 =
        SimulatedArrow.velocityFor(point.subtract(source), ticks).subtract(shot.movement)

    /**
     * Whether an arrow on this [flight] gets through: 0 when a block is in its way, else more the more sides are free
     * as far as arrows spread, up to 1. [below] is how much room it needs under it from the start.
     *
     * From LiquidBounce: [AutoBowArrowClearance.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowClearance.kt#L70-L164)
     */
    fun clearance(flight: Flight, below: Double): Double {
        var velocity = velocity(flight)
        val right = velocity.right()
        val ticks = ceil(flight.ticks).toInt().coerceIn(1, MAX_TICKS)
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
            velocity = SimulatedArrow.slow(velocity)
        }
        return 0.36 + 0.16 * sides.count { it }
    }

    private fun isClear(from: Vec3, to: Vec3, aside: Vec3): Boolean = isClear(from.add(aside), to.add(aside))

    private fun isClear(from: Vec3, to: Vec3): Boolean =
        level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, shooter)).type == HitResult.Type.MISS

    /**
     * Whether the shooter could see [point].
     */
    fun isVisible(point: Vec3): Boolean = isClear(eye, point)

    companion object {
        /**
         * The [clearance] of a flight with all sides free.
         */
        const val WIDE = 0.99
        private const val MAX_TICKS = 42
    }
}

/**
 * An arrow shot along [rotation] that arrives after [ticks].
 */
internal class Flight(val rotation: ViewRotation, val ticks: Double)
