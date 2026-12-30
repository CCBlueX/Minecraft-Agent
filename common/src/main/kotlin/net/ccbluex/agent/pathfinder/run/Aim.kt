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

import it.unimi.dsi.fastutil.floats.Float2ObjectOpenHashMap
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.simulation.PlayerMotion
import java.util.SplittableRandom
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Aims hops at spots. Where nothing is in the way each push moves a player on by a known part of it, so how long to run
 * and where to face for a jump follow from its speed.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Aim(
    private val flights: Flights,
    private val maxDrop: Double,
    private val maxRise: Double,
    private val random: SplittableRandom,
) {

    /**
     * How far a jump gets by the speed before its run-up, [glide] times that, and by the [push] up to its first tick.
     */
    private class TakeOff(val glide: Double, val push: Double)

    private val plainTakeOffs = buildTakeOffs(PlayerMotion.PLAIN_FRICTION, jumps = true)
    private val plainDropTakeOffs = buildTakeOffs(PlayerMotion.PLAIN_FRICTION, jumps = false)

    /**
     * By friction, by the ticks in the air and by those of the run-up.
     */
    private val takeOffs = Float2ObjectOpenHashMap<Array<Array<TakeOff>>>()
    private val dropTakeOffs = Float2ObjectOpenHashMap<Array<Array<TakeOff>>>()

    private fun buildTakeOffs(friction: Float, jumps: Boolean): Array<Array<TakeOff>> =
        Array(Bend.LONGEST_AIR + 1) { ticks ->
            Array(LONGEST_RUN + 1) { run -> takeOff(friction, run, ticks, jumps) }
        }

    private fun takeOffs(friction: Float, air: Int, jumps: Boolean = true): Array<TakeOff> {
        val plain = if (jumps) plainTakeOffs else plainDropTakeOffs
        if (friction == PlayerMotion.PLAIN_FRICTION) return plain[air]
        val map = if (jumps) takeOffs else dropTakeOffs
        val table = map.get(friction) ?: buildTakeOffs(friction, jumps).also { map.put(friction, it) }
        return table[air]
    }

    private fun takeOff(friction: Float, run: Int, air: Int, jumps: Boolean): TakeOff {
        var glide = 0.0
        var kept = 1.0
        var push = 0.0
        var gained = 0.0
        for (tick in 0..run) {
            gained += Flights.groundPush(friction) + if (jumps && tick == run) Flights.JUMP_PUSH else 0.0
            glide += kept
            push += gained
            kept *= friction * Flights.AIR_DRAG
            gained *= friction * Flights.AIR_DRAG
        }
        return TakeOff(glide + kept * Flights.carry(air), push + gained * Flights.carry(air))
    }

    /**
     * The ticks after the one of the jump until a player has to be over [to] to land there; below 0 where it does not
     * get so high.
     */
    private fun airTicks(from: Spot, to: Spot, bounceSpeed: Double = 0.0): Int {
        val ticks = if (bounceSpeed > 0.0) {
            flights.bounceTicks(bounceSpeed, to.top - from.top, from.room)
        } else {
            flights.jumpTicks(to.top - from.top, from.room)
        }
        return minOf(ticks - 2, Bend.LONGEST_AIR)
    }

    private fun dropLimit(to: Spot): Double = when {
        to.fallScale <= 0f -> Double.POSITIVE_INFINITY
        to.fallScale < 1f -> maxDrop / to.fallScale
        else -> maxDrop
    }

    private fun mustDrop(from: Spot, to: Spot): Boolean = from.top - to.top > dropLimit(to) - minOf(from.room, maxRise)

    private fun dropAirTicks(from: Spot, to: Spot): Int {
        val fall = from.top - to.top
        return if (fall > 0.1) minOf(flights.dropTicks(fall) - 1, Bend.LONGEST_AIR) else -1
    }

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
            val totals = DoubleArray(targets.size)
            var least = Double.POSITIVE_INFINITY
            for (i in targets.indices) {
                val total = (ticks(targets[i]) + targets[i].left).toDouble()
                totals[i] = total
                if (total < least) least = total
            }
            var sum = 0.0
            for (i in targets.indices) {
                sum += exp((least - totals[i]) / WORSE)
                sums[i] = sum
            }
        }

        fun next(): Hop {
            val at = random.nextDouble() * sums.last()
            var picked = targets.lastIndex
            for (i in sums.indices) {
                if (sums[i] >= at) {
                    picked = i
                    break
                }
            }
            val target = targets[picked]
            if (from.canIceBoost && motion.horizontalSpeed < ICE_BOOST_TARGET && random.nextInt(2) == 0) {
                return headhitterHop(target, spread = 6f)
            }
            if (from.room < HEADHITTER_ROOM && target.y == from.y && random.nextInt(3) == 0) {
                return headhitterHop(target, spread = 8f)
            }
            return (if (random.nextInt(5) < 3) exact(target) else null) ?: rough(target)
        }

        private fun headhitterHop(target: Spot, spread: Float): Hop {
            val launch = Vec3(target.centerX - motion.x, 0.0, target.centerZ - motion.z).yRot + random.spread(spread)
            return Hop(
                run = 0,
                held = Hop.LONGEST,
                approach = 0f,
                launch = launch,
                curve = Curve(random.spread(4f), random.spread(7f)),
                side = side(),
                jumps = true,
            )
        }

        /**
         * The fewest ticks a hop to [target] takes.
         */
        private fun ticks(target: Spot): Int {
            val dropAir = dropAirTicks(from, target)
            if (mustDrop(from, target)) {
                val dropRun = if (dropAir < 0) -1 else shortestRun(target, dropAir, gain = 1.0, jumps = false)
                return if (dropRun < 0) OUT_OF_REACH else dropRun + dropAir + 1
            }
            val bounceSpeed = if (from.bounce > 0f && motion.deltaY > 0.1) motion.deltaY else 0.0
            val air = airTicks(from, target, bounceSpeed)
            val jumpRun = if (air < 0) -1 else shortestRun(target, air, gain = 1.0, jumps = true)
            if (jumpRun >= 0) return jumpRun + air + 2
            if (dropAir < 0) return OUT_OF_REACH
            val dropRun = shortestRun(target, dropAir, gain = 1.0, jumps = false)
            return if (dropRun < 0) OUT_OF_REACH else dropRun + dropAir + 1
        }

        private fun shortestRun(target: Spot, air: Int, gain: Double, jumps: Boolean): Int {
            val list = takeOffs(from.friction, air, jumps)
            val straight = STRAIGHT[air] * gain
            val baseX = target.centerX - motion.x
            val baseZ = target.centerZ - motion.z
            val vx = motion.deltaX
            val vz = motion.deltaZ
            for (run in list.indices) {
                val takeOff = list[run]
                val mx = baseX - takeOff.glide * vx
                val mz = baseZ - takeOff.glide * vz
                val rx = mx - Mth.clamp(mx, -EDGE, EDGE)
                val rz = mz - Mth.clamp(mz, -EDGE, EDGE)
                val maxReach = takeOff.push + straight
                if (rx * rx + rz * rz <= maxReach * maxReach) {
                    return run
                }
            }
            return -1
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
            if (mustDrop(from, target)) {
                val dropAir = dropAirTicks(from, target)
                return if (dropAir >= 0) {
                    (1..TRIES).firstNotNullOfOrNull { exact(target, dropAir, jumps = false) }
                } else {
                    null
                }
            }
            val bounceSpeed = if (from.bounce > 0f && motion.deltaY > 0.1) motion.deltaY else 0.0
            val air = airTicks(from, target, bounceSpeed)
            return if (air < 0) null else (1..TRIES).firstNotNullOfOrNull { exact(target, air, jumps = true) }
        }

        private fun exact(target: Spot, air: Int, jumps: Boolean): Hop? {
            val side = side()
            val gain = if (side == 0) 1.0 else 1 / 0.98
            val soonest = shortestRun(target, air, gain, jumps)
            if (soonest < 0) return null
            val run = if (random.nextInt(5) == 0) minOf(soonest + random.nextInt(1, 4), LONGEST_RUN) else soonest
            val takeOff = takeOffs(from.friction, air, jumps)[run]
            val way = toAnywhere(toMiddle(target, takeOff), reach(takeOff, air, gain))
            val flight = Bend.random(air, random).flight(way.horizontalDistance(), takeOff.push, gain)
            val approach = if (random.nextInt(4) == 0) random.spread(60f) else 0f
            return flight?.let {
                Hop(run, Hop.LONGEST, approach, launch = way.yRot - it.way.yRot, it.curve, side, jumps)
            }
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
        const val LONGEST_RUN = 12
        const val OUT_OF_REACH = 40
        const val TRIES = 3
        const val SLOW = 0.1
        const val ICE_BOOST_TARGET = 0.72
        const val HEADHITTER_ROOM = 0.55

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
