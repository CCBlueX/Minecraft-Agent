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
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.sqrt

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
     * The ticks after the one of the jump until a player has to be over [to] to land there; below 0 where it does not
     * get so high.
     */
    private fun airTicks(from: Spot, to: Spot): Int =
        minOf(flights.jumpTicks(to.top - from.top, from.room) - 2, Bend.LONGEST_AIR)

    /**
     * The side key of a hop, mostly one of them.
     */
    fun side(): Int = when {
        random.nextInt(10) == 0 -> 0
        random.nextBoolean() -> 1
        else -> -1
    }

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
            return (if (random.nextInt(5) < 3) exact(target) else null) ?: rough(target)
        }

        /**
         * The fewest ticks a hop to [target] takes.
         */
        private fun ticks(target: Spot): Int {
            val air = airTicks(from, target)
            val run = if (air < 0) -1 else shortestRun(target, air, gain = 1.0)
            return if (run < 0) OUT_OF_REACH else run + air + 2
        }

        private fun shortestRun(target: Spot, air: Int, gain: Double): Int =
            takeOffs(from.friction, air).indexOfFirst {
                toRim(toMiddle(target, it)).horizontalDistance() <= reach(it, air, gain)
            }

        private fun reach(takeOff: TakeOff, air: Int, gain: Double): Double = takeOff.push + STRAIGHT[air] * gain

        /**
         * From where its speed alone gets a player by [takeOff] to the middle of [target].
         */
        private fun toMiddle(target: Spot, takeOff: TakeOff): Vec3 = Vec3(
            target.centerX - motion.x - takeOff.glide * motion.deltaX,
            0.0,
            target.centerZ - motion.z - takeOff.glide * motion.deltaZ,
        )

        /**
         * The shortest part of the way [toMiddle] of a block on which a player lands on it.
         */
        private fun toRim(toMiddle: Vec3): Vec3 = Vec3(
            toMiddle.x - toMiddle.x.coerceIn(-EDGE, EDGE), 0.0, toMiddle.z - toMiddle.z.coerceIn(-EDGE, EDGE),
        )

        /**
         * A way of up to [reach] on which a player lands on a random point of the block, [toMiddle] of which it is.
         */
        private fun toAnywhere(toMiddle: Vec3, reach: Double): Vec3 {
            val rim = toRim(toMiddle)
            val point = toMiddle.add(random.nextDouble(-EDGE, EDGE), 0.0, random.nextDouble(-EDGE, EDGE))
            val on = point.subtract(rim)
            val along = rim.dot(on)
            val rest = maxOf(Mth.square(reach) - rim.lengthSqr(), 0.0)
            val part = (sqrt(Mth.square(along) + on.lengthSqr() * rest) - along) / on.lengthSqr()
            return if (part < 1.0) rim.add(on.scale(part * (1.0 - Mth.square(random.nextDouble())))) else point
        }

        /**
         * A hop that ends on [target] unless something is in its way, null where a few tries find none.
         */
        private fun exact(target: Spot): Hop? {
            val air = airTicks(from, target)
            return if (air < 0) null else (1..TRIES).firstNotNullOfOrNull { exact(target, air) }
        }

        private fun exact(target: Spot, air: Int): Hop? {
            val side = side()
            val gain = if (side == 0) 1.0 else 1 / 0.98
            val soonest = shortestRun(target, air, gain)
            if (soonest < 0) {
                return null
            }
            val run = if (random.nextInt(5) == 0) minOf(soonest + random.nextInt(1, 4), LONGEST_RUN) else soonest
            val takeOff = takeOffs(from.friction, air)[run]
            val way = toAnywhere(toMiddle(target, takeOff), reach(takeOff, air, gain))
            val flight = Bend.random(air, random).flight(way.horizontalDistance(), takeOff.push, gain) ?: return null
            val approach = if (random.nextInt(4) == 0) random.spread(60f) else 0f
            return Hop(run, Hop.LONGEST, approach, launch = way.yRot - flight.way.yRot, flight.curve, side)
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
            val run = when {
                motion.horizontalSpeed < SLOW -> random.nextInt(LONGEST_RUN)
                random.nextInt(5) < 3 -> 0
                else -> random.nextInt(1, 1 + random.nextInt(1, LONGEST_RUN))
            }
            val held = if (random.nextInt(4) == 0) random.nextInt(Curve.FLIGHT_TICKS) else Hop.LONGEST
            val approach = if (random.nextInt(3) == 0) random.spread(60f) else 0f
            val from = random.spread(12f)
            return Hop(run, held, approach, launch, Curve(from, from + curve * 2 + random.spread(12f)), side())
        }
    }

    private companion object {
        /**
         * By friction, by the ticks in the air and by those of the run-up.
         */
        val TAKE_OFFS = ConcurrentHashMap<Float, List<List<TakeOff>>>()

        fun takeOffs(friction: Float, air: Int): List<TakeOff> = TAKE_OFFS.getOrPut(friction) {
            List(Bend.LONGEST_AIR + 1) { ticks -> List(LONGEST_RUN + 1) { run -> takeOff(friction, run, ticks) } }
        }[air]

        fun takeOff(friction: Float, run: Int, air: Int): TakeOff {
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
            return TakeOff(glide + kept * Flights.carry(air), push + gained * Flights.carry(air))
        }

        const val LONGEST_RUN = 12
        const val OUT_OF_REACH = 40
        const val TRIES = 3
        const val SLOW = 0.1

        /**
         * How many ticks more by way of a target make hops to it about a third as likely.
         */
        const val WORSE = 4.0

        /**
         * How far from the middle of a block a player still lands on it.
         */
        const val EDGE = 0.79

        /**
         * How far pushing straight on gets a player in so many ticks in the air.
         */
        val STRAIGHT = DoubleArray(Bend.LONGEST_AIR + 1) { Bend.way(Curve(0f, 0f), it).z }
    }
}

/**
 * Up to [width] either way, mostly little.
 *
 * @agent claude-opus-5-6
 */
internal fun SplittableRandom.spread(width: Float): Float =
    ((nextDouble() + nextDouble() + nextDouble()) / 1.5 - 1.0).toFloat() * width
