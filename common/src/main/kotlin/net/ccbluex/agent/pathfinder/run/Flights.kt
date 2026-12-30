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
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * How many ticks hops take. How much higher one lands and how much room is above the head decide how long it is in the
 * air: a player that hits its head lands and jumps again sooner. On ice it also keeps more of its speed.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Flights(private val traits: MotionTraits) {

    /**
     * The air times by the heights that decide them, in sixteenths of a block.
     */
    private val jumps = Int2IntOpenHashMap().apply { defaultReturnValue(-1) }
    private val drops = Int2IntOpenHashMap().apply { defaultReturnValue(-1) }

    private val plainDistances = DoubleArray(LONGEST + 1) { steadyDistance(it, PlayerMotion.PLAIN_FRICTION) }

    /**
     * How far hops of so many ticks get off ground of some friction once each is as fast as the one before.
     */
    private val distances = Float2ObjectOpenHashMap<DoubleArray>()
    private val boosted = Float2ObjectOpenHashMap<DoubleArray>()

    private fun distances(friction: Float): DoubleArray {
        if (friction == PlayerMotion.PLAIN_FRICTION) {
            return plainDistances
        }
        return distances.get(friction)
            ?: DoubleArray(LONGEST + 1) { steadyDistance(it, friction) }.also { distances.put(friction, it) }
    }

    private fun boostedDistances(friction: Float): DoubleArray {
        if (friction <= PlayerMotion.PLAIN_FRICTION) return distances(friction)
        return boosted.get(friction)
            ?: DoubleArray(LONGEST + 1) { boostedDistance(it, friction) }.also { boosted.put(friction, it) }
    }

    /**
     * The ticks a block takes on level ground of [friction] with [room] above the head.
     */
    fun pace(room: Double, friction: Float): Double = jumpTicks(0.0, room).let { it / distances(friction)[it] }

    /**
     * How far any jump gets that lands [rise] blocks higher.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun reach(rise: Int, friction: Float = HIGHEST_FRICTION): Double =
        minOf(EDGES + boostedDistances(friction)[jumpTicks(minOf(rise, 1).toDouble(), OPEN)], Clearance.LONGEST_HOP)

    /**
     * How far a non-jumping drop gets that lands [fall] blocks lower.
     *
     * @agent gemini-4-neon
     */
    fun dropReach(fall: Double): Double = EDGES + dropTicks(fall) * DROP_SPEED

    /**
     * The ticks of a jump [distance] far off ground of [friction] that lands [rise] higher, infinite where it does not
     * get there. When [boosted] is true on ice with a nearby headhitter, allows higher boosted launch reach.
     */
    fun jump(distance: Double, rise: Double, room: Double, friction: Float, boosted: Boolean = false): Double {
        val ticks = jumpTicks(rise, room)
        if (ticks == 0) return Double.POSITIVE_INFINITY
        val steady = distances(friction)[ticks]
        if (distance <= EDGES + steady) {
            return maxOf(ticks.toDouble(), distance * ticks / steady)
        }
        if (boosted && friction > PlayerMotion.PLAIN_FRICTION &&
            distance <= EDGES + boostedDistances(friction)[ticks]
        ) {
            return ticks + ICE_BUILDUP_TICKS
        }
        return Double.POSITIVE_INFINITY
    }

    /**
     * The ticks of a run off the edge [distance] far that lands [fall] lower, infinite where it does not get there.
     */
    fun drop(distance: Double, fall: Double): Double {
        val ticks = dropTicks(fall)
        return if (ticks == 0 || distance > EDGES + ticks * DROP_SPEED) {
            Double.POSITIVE_INFINITY
        } else {
            maxOf(ticks.toDouble(), distance * DROP_PACE)
        }
    }

    /**
     * The ticks of a bounce off a block of [restitution] reaching [distance] far and [rise] higher, infinite where it
     * cannot get there.
     *
     * @agent gemini-4-neon
     */
    fun bounce(distance: Double, rise: Double, restitution: Float): Double {
        if (restitution <= 0f) return Double.POSITIVE_INFINITY
        val speed = minOf(MAX_BOUNCE_SPEED * restitution.toDouble(), MAX_BOUNCE_SPEED)
        val ticks = airTime(speed, rise, OPEN)
        if (ticks == 0) return Double.POSITIVE_INFINITY
        val reach = EDGES + distances(PlayerMotion.PLAIN_FRICTION)[ticks]
        return if (distance > reach) Double.POSITIVE_INFINITY else maxOf(ticks.toDouble(), distance * DROP_PACE)
    }

    /**
     * The ticks until a player running off an edge lands [fall] lower, 0 where it does not.
     *
     * @agent gemini-4-neon
     */
    fun dropTicks(fall: Double): Int {
        val key = sixteenths(fall)
        val cached = drops.get(key)
        return if (cached >= 0) {
            cached
        } else {
            airTime(PlayerMotion.RESTING.y, -fall, OPEN).also { drops.put(key, it) }
        }
    }

    /**
     * The ticks of a bounce launch starting with vertical [speed] that lands [rise] higher with [room] above the head,
     * 0 where it does not get so high.
     *
     * @agent gemini-4-neon
     */
    fun bounceTicks(speed: Double, rise: Double, room: Double): Int = airTime(speed, rise, room)

    /**
     * The ticks of a jump that lands [rise] higher with [room] above the head, 0 where it does not get so high.
     */
    fun jumpTicks(rise: Double, room: Double): Int {
        val key = sixteenths(rise) * ROOMS + sixteenths(room)
        val cached = jumps.get(key)
        return if (cached >= 0) cached else airTime(traits.jumpPower, rise, room).also { jumps.put(key, it) }
    }

    private fun sixteenths(height: Double): Int = (height * 16).roundToInt()

    /**
     * The ticks until a player leaving the ground with [speed] lands [rise] higher, 0 where it does not.
     */
    private fun airTime(speed: Double, rise: Double, room: Double): Int {
        var height = 0.0
        var motion = speed
        for (tick in 1..LONGEST) {
            if (motion < 0.0 && height + motion <= rise + TOLERANCE) {
                return if (height >= rise - TOLERANCE) tick else 0
            }
            height += motion
            if (height > room) {
                height = room
                motion = 0.0
            }
            motion = (motion - DEFAULT_BASE_GRAVITY) * BASE_VERTICAL_AIR_DRAG
        }
        return 0
    }

    private fun boostedDistance(ticks: Int, friction: Float): Double {
        var step = ICE_LAUNCH_SPEED
        var distance = 0.0
        for (tick in 1..ticks) {
            step = when (tick) {
                1 -> step * AIR_DRAG + groundPush(friction) + JUMP_PUSH
                2 -> step * friction * AIR_DRAG + AIR_PUSH
                else -> step * AIR_DRAG + AIR_PUSH
            }
            distance += step
        }
        return maxOf(distance, steadyDistance(ticks, friction))
    }

    private fun steadyDistance(ticks: Int, friction: Float): Double {
        val push = groundPush(friction) + JUMP_PUSH
        var step = 0.0
        var distance = 0.0
        repeat(STEADY_AFTER) {
            step = step * AIR_DRAG + push
            distance = step
            for (tick in 2..ticks) {
                step = step * (if (tick == 2) friction * AIR_DRAG else AIR_DRAG) + AIR_PUSH
                distance += step
            }
        }
        return distance
    }

    companion object {
        /**
         * The room above the head where nothing is.
         */
        const val OPEN = 9.0

        private const val ROOMS = 256
        private const val LONGEST = 80
        private const val STEADY_AFTER = 60
        private const val TOLERANCE = 1.0E-6

        /**
         * How much further than its middle a player reaches from one block and onto the other.
         */
        private const val EDGES = 2.1
        private const val DROP_SPEED = 0.3
        private const val DROP_PACE = 3.56
        private const val MAX_BOUNCE_SPEED = 1.45
        private const val ICE_LAUNCH_SPEED = 0.72
        private const val ICE_BUILDUP_TICKS = 2.0

        private const val BASE_FRICTION = 0.6
        private const val HIGHEST_FRICTION = 0.989f
        private const val GROUND_PUSH = 0.1274

        /**
         * What a sprint jump adds to the speed, and a tick in the air, and how much of it each tick keeps.
         */
        const val JUMP_PUSH = 0.2
        const val AIR_PUSH = 0.02548
        const val AIR_DRAG = 0.91

        /**
         * How many times its speed a player gets on within so many [ticks] in the air.
         */
        fun carry(ticks: Int): Double = (1.0 - AIR_DRAG.pow(ticks)) / (1.0 - AIR_DRAG)

        /**
         * What a tick of sprinting on ground of [friction] adds to the speed.
         */
        fun groundPush(friction: Float): Double =
            GROUND_PUSH * if (friction > BASE_FRICTION) (BASE_FRICTION / friction).pow(3) else 1.0
    }
}
