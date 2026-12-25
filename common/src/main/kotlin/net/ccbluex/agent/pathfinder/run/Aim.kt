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
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.simulation.PlayerMotion
import java.util.SplittableRandom
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Aims hops at spots. Where nothing is in the way each push moves a player on by a known part of it, so how long to run
 * and where to face for a jump follow from its speed.
 *
 * @agent claude-opus-5-6
 */
internal class Aim(private val flights: Flights, private val random: SplittableRandom) {

    /**
     * How far a jump gets by the speed before its run-up, [glide] times that, and by the [push] up to its first tick.
     */
    private class TakeOff(val glide: Double, val push: Double)

    /**
     * By friction, by the ticks in the air and by those of the run-up.
     */
    private val takeOffs = HashMap<Float, List<List<TakeOff>>>()

    private fun takeOffs(friction: Float, air: Int): List<TakeOff> = takeOffs.getOrPut(friction) {
        List(LONGEST_AIR + 1) { ticks -> List(LONGEST_RUN + 1) { run -> takeOff(friction, run, ticks) } }
    }[air]

    private fun takeOff(friction: Float, run: Int, air: Int): TakeOff {
        var glide = 0.0
        var kept = 1.0
        var push = 0.0
        var gained = 0.0
        for (tick in 0..run) {
            gained += Flights.groundPush(friction) + if (tick == run) Flights.JUMP_PUSH else 0.0
            glide += kept
            push += gained
            kept *= friction * Flights.AIR_DRAG
            gained *= friction * Flights.AIR_DRAG
        }
        return TakeOff(glide + kept * CARRY[air], push + gained * CARRY[air])
    }

    /**
     * The ticks after the one of the jump until a player has to be over [to] to land there; below 0 where it does not
     * get so high.
     */
    private fun airTicks(from: Spot, to: Spot): Int =
        minOf(flights.jumpTicks(to.top - from.top, from.room) - 2, LONGEST_AIR)

    /**
     * Hops for a player on [from] that moves as [motion], to [targets], the more to each the sooner the goal is reached
     * by way of it.
     */
    inner class Hops(private val motion: PlayerMotion, private val from: Spot, private val targets: List<Spot>) {

        private val sums = DoubleArray(targets.size)

        init {
            val totals = targets.map { ticks(it) + it.left }
            val least = totals.min()
            var sum = 0.0
            totals.forEachIndexed { index, total ->
                sum += exp((least - total) / WORSE)
                sums[index] = sum
            }
        }

        fun next(): Hop {
            val at = random.nextDouble() * sums.last()
            val target = targets[sums.indexOfFirst { it >= at }]
            return (if (random.nextInt(5) < 2) exact(target) else null) ?: rough(target)
        }

        /**
         * The fewest ticks a hop to [target] takes.
         */
        private fun ticks(target: Spot): Int {
            val air = airTicks(from, target)
            if (air < 0) {
                return OUT_OF_REACH
            }
            val run = takeOffs(from.friction, air).indexOfFirst {
                val x = maxOf(abs(target.centerX - motion.x - it.glide * motion.deltaX) - EDGE, 0.0)
                val z = maxOf(abs(target.centerZ - motion.z - it.glide * motion.deltaZ) - EDGE, 0.0)
                Mth.length(x, z) <= it.push + STRAIGHT[air]
            }
            return if (run < 0) OUT_OF_REACH else run + air + 2
        }

        /**
         * A hop that ends on [target] unless something is in its way, null where a few tries find none.
         */
        private fun exact(target: Spot): Hop? {
            val air = airTicks(from, target)
            return if (air < 0) null else (1..TRIES).firstNotNullOfOrNull { exact(target, air) }
        }

        private fun exact(target: Spot, air: Int): Hop? {
            val isWide = random.nextBoolean()
            val first = random.spread(if (isWide) 70f else 12f)
            val turn = random.spread(if (isWide) 200f else 70f)
            val (along, across) = flight(air, first, turn)
            val x = target.centerX + random.nextDouble(-EDGE, EDGE) - motion.x
            val z = target.centerZ + random.nextDouble(-EDGE, EDGE) - motion.z
            val hops = takeOffs(from.friction, air).asSequence().mapIndexedNotNull { run, takeOff ->
                val way = Vec3(x - takeOff.glide * motion.deltaX, 0.0, z - takeOff.glide * motion.deltaZ)
                val reach = Vec3(-across, 0.0, takeOff.push + along)
                if (abs(Mth.length(reach.x, reach.z) - Mth.length(way.x, way.z)) <= CLOSE) {
                    val launch = way.yRot - reach.yRot
                    Hop(run, Hop.LONGEST, launch, launch + first, launch + first + turn)
                } else {
                    null
                }
            }
            return hops.drop(if (random.nextInt(5) == 0) random.nextInt(1, 4) else 0).firstOrNull()
        }

        /**
         * A hop to a random point of [target], aimed so that the speed sideways to it is used up on the way.
         */
        private fun rough(target: Spot): Hop {
            val x = target.centerX + random.nextDouble(-0.7, 0.7) - motion.x
            val z = target.centerZ + random.nextDouble(-0.7, 0.7) - motion.z
            val sideways = (motion.deltaX * z - motion.deltaZ * x) / maxOf(Mth.length(x, z), 0.01)
            val lead = asin((sideways * 1.7).coerceIn(-1.0, 1.0)).toFloat() * Mth.RAD_TO_DEG
            val curve = random.spread(30f)
            val launch = Vec3(x, 0.0, z).yRot + lead - curve + random.spread(12f)
            val flight = launch + random.spread(12f)
            val run = when {
                motion.horizontalSpeed < SLOW -> random.nextInt(LONGEST_RUN)
                random.nextInt(5) < 3 -> 0
                else -> random.nextInt(1, 1 + random.nextInt(1, LONGEST_RUN))
            }
            val held = if (random.nextInt(4) == 0) random.nextInt(Hop.FLIGHT_TICKS) else Hop.LONGEST
            return Hop(run, held, launch, flight, flight + curve * 2 + random.spread(12f))
        }
    }

    private companion object {
        const val LONGEST_AIR = 40
        const val LONGEST_RUN = 12
        const val OUT_OF_REACH = 40
        const val TRIES = 12
        const val SLOW = 0.1

        /**
         * How many ticks more by way of a target make hops to it about a third as likely.
         */
        const val WORSE = 4.0

        /**
         * How far from the middle of a block a player surely lands on it, and how close to its aim a hop has to end.
         */
        const val EDGE = 0.75
        const val CLOSE = 0.2

        /**
         * How many times its speed a player gets on in so many ticks in the air, and how far by pushing straight on.
         */
        val CARRY = DoubleArray(LONGEST_AIR + 1) { (1.0 - Flights.AIR_DRAG.pow(it)) / (1.0 - Flights.AIR_DRAG) }
        val STRAIGHT = DoubleArray(LONGEST_AIR + 1) { air -> flight(air, 0f, 0f).first }

        /**
         * How far pushing gets a player in [air] ticks along and across the way it jumped, facing [first] degrees off
         * it and turning on by [turn].
         */
        fun flight(air: Int, first: Float, turn: Float): Pair<Double, Double> {
            var along = 0.0
            var across = 0.0
            for (tick in 1..air) {
                val angle = (first + turn * minOf(tick.toFloat() / Hop.FLIGHT_TICKS, 1f)) * Mth.DEG_TO_RAD
                val push = Flights.AIR_PUSH * CARRY[air - tick + 1]
                along += push * cos(angle)
                across += push * sin(angle)
            }
            return along to across
        }
    }
}

/**
 * Up to [width] either way, mostly little.
 *
 * @agent claude-opus-5-6
 */
internal fun SplittableRandom.spread(width: Float): Float =
    ((nextDouble() + nextDouble() + nextDouble()) / 1.5 - 1.0).toFloat() * width
