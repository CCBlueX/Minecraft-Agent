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
import net.ccbluex.agent.math.Vec3
import java.util.SplittableRandom
import kotlin.math.cos
import kotlin.math.sin

/**
 * How far pushing along [curve] gets a player within [air] ticks after its jump, by how much of the curve it turns: the
 * more, the less far.
 *
 * @agent claude-opus-5-6
 */
internal class Bend(private val curve: Curve, air: Int) {

    /**
     * A flight along [curve] that gets [way] far, to where a player jumps being along z.
     */
    class Flight(val curve: Curve, val way: Vec3)

    private val wayX = DoubleArray(PARTS + 1)
    private val wayZ = DoubleArray(PARTS + 1)

    init {
        for (part in 0..PARTS) {
            val w = way(bent(part.toDouble()), air)
            wayX[part] = w.x
            wayZ[part] = w.z
        }
    }

    private fun bent(part: Double): Curve {
        val share = (part / PARTS).toFloat()
        return curve.copy(from = curve.from * share, to = curve.to * share)
    }

    /**
     * The flight that gets [distance] far after a jump that [push]es as far by itself, null where even all of the curve
     * gets further. Each tick in the air pushes [gain] times as hard as forward alone.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun flight(distance: Double, push: Double, gain: Double): Flight? {
        val distSqr = distance * distance
        var part = -1
        for (candidate in 1..PARTS) {
            val wx = wayX[candidate] * gain
            val wz = wayZ[candidate] * gain + push
            if (wx * wx + wz * wz <= distSqr) {
                part = candidate
                break
            }
        }
        if (part < 0) {
            return null
        }
        val fx = wayX[part - 1] * gain
        val fz = wayZ[part - 1] * gain + push
        val ex = wayX[part] * gain
        val ez = wayZ[part] * gain + push
        val furtherDist = Mth.length(fx, fz)
        val endDist = Mth.length(ex, ez)
        val excess = furtherDist - endDist
        val back = ((distance - endDist) / maxOf(excess, TOLERANCE)).coerceAtMost(1.0)
        return Flight(bent(part - back), Vec3(Mth.lerp(back, ex, fx), 0.0, Mth.lerp(back, ez, fz)))
    }

    companion object {
        private const val PARTS = 32
        private const val TOLERANCE = 1.0E-9
        private const val CURVES = 48

        /**
         * By the ticks in the air, half of them wide and half of them turning late.
         */
        private val BENDS = List(LONGEST_AIR + 1) { air -> lazy { curves().map { Bend(it, air) } } }

        const val LONGEST_AIR = 40

        fun random(air: Int, random: SplittableRandom): Bend = BENDS[air].value[random.nextInt(CURVES)]

        private fun curves(): List<Curve> {
            val random = SplittableRandom(0)
            return List(CURVES) {
                val from = random.spread(if (it % 2 == 0) 90f else 30f)
                val turn = random.nextDouble(60.0, 260.0).toFloat() * if (random.nextBoolean()) 1 else -1
                val hold = if (it % 4 < 2) random.nextInt(8) else 0
                Curve(from, from + turn, hold, if (hold > 0) random.nextInt(1, 9) else Curve.FLIGHT_TICKS)
            }
        }

        /**
         * How far pushing along [curve] gets a player within [air] ticks, the way it jumps being along z.
         */
        fun way(curve: Curve, air: Int): Vec3 {
            var x = 0.0
            var z = 0.0
            for (tick in 1..air) {
                val yRot = curve.yRot(tick) * Mth.DEG_TO_RAD
                val push = Flights.AIR_PUSH * Flights.carry(air - tick + 1)
                x -= push * sin(yRot)
                z += push * cos(yRot)
            }
            return Vec3(x, 0.0, z)
        }
    }
}
