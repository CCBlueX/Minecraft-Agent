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

import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_HORIZONTAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * How far a jump gets by the speed before its run-up, [glide] times that, and by the [push] up to its first tick.
 *
 * @agent claude-opus-5-6
 */
internal class TakeOff(val glide: Double, val push: Double)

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
    private val jumps = ConcurrentHashMap<Int, Int>()
    private val drops = ConcurrentHashMap<Int, Int>()

    /**
     * How far hops of so many ticks get off ground of some friction once each is as fast as the one before.
     */
    private val distances = ConcurrentHashMap<Float, DoubleArray>()
    private val boosted = ConcurrentHashMap<Float, DoubleArray>()

    /**
     * By friction, by the ticks in the air and by those of the run-up.
     */
    private val jumpTakeOffs = ConcurrentHashMap<Float, List<List<TakeOff>>>()
    private val dropTakeOffs = ConcurrentHashMap<Float, List<List<TakeOff>>>()

    /**
     * The speed of a steady sprint over plain ground.
     */
    private val runSpeed = groundPush(PlayerMotion.PLAIN_FRICTION) / (1.0 - PlayerMotion.PLAIN_FRICTION * AIR_DRAG)

    /**
     * How far off an edge a player gets by the ticks it falls, at most: running on from the landing of a hop.
     *
     * @agent claude-opus-5-6
     */
    private val dropDistances = PlayerMotion.PLAIN_FRICTION.let { friction ->
        val landing = steadyHop(jumpTicks(0.0, OPEN), friction).speed * AIR_DRAG + groundPush(friction)
        DoubleArray(LONGEST + 1) { glide(landing, it, friction).distance }
    }
    private val longest = boostedDistances(Block.highestFriction)

    private fun distances(friction: Float): DoubleArray =
        distances.getOrPut(friction) { DoubleArray(LONGEST + 1) { steadyHop(it, friction).distance } }

    private fun boostedDistances(friction: Float): DoubleArray = if (friction <= PlayerMotion.PLAIN_FRICTION) {
        distances(friction)
    } else {
        boosted.getOrPut(friction) { DoubleArray(LONGEST + 1) { boostedDistance(it, friction) } }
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
    fun reach(rise: Int): Double =
        minOf(EDGES + longest[jumpTicks(minOf(rise, 1).toDouble(), OPEN)], Clearance.LONGEST_HOP)

    /**
     * How far a non-jumping drop gets that lands [fall] blocks lower.
     *
     * @agent gemini-4-neon
     */
    fun dropReach(fall: Double): Double = EDGES + dropDistances[dropTicks(fall)]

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
            return ticks + 2.0
        }
        return Double.POSITIVE_INFINITY
    }

    /**
     * The ticks of a run off the edge [distance] far that lands [fall] lower, infinite where it does not get there.
     */
    fun drop(distance: Double, fall: Double): Double {
        val ticks = dropTicks(fall)
        return if (ticks == 0 || distance > EDGES + dropDistances[ticks]) {
            Double.POSITIVE_INFINITY
        } else {
            maxOf(ticks.toDouble(), distance / runSpeed)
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
        return if (distance > reach) Double.POSITIVE_INFINITY else maxOf(ticks.toDouble(), distance / runSpeed)
    }

    /**
     * Whether a player that falls [fall] onto a block of [restitution] bounces [rise] high.
     *
     * @agent claude-opus-5-6
     */
    fun canBounce(fall: Double, rise: Double, restitution: Float): Boolean {
        val speed = (1..dropTicks(fall)).fold(0.0) { speed, _ -> fallFaster(speed) }
        return airTime(speed * restitution, rise, OPEN) > 0
    }

    private fun fallFaster(speed: Double): Double = (speed + DEFAULT_BASE_GRAVITY) * BASE_VERTICAL_AIR_DRAG

    /**
     * The ticks until a player running off an edge lands [fall] lower, 0 where it does not.
     *
     * @agent gemini-4-neon
     */
    fun dropTicks(fall: Double): Int =
        drops.getOrPut(sixteenths(fall)) { airTime(PlayerMotion.RESTING.y, -fall, OPEN) }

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
    fun jumpTicks(rise: Double, room: Double): Int =
        jumps.getOrPut(sixteenths(rise) * 256 + sixteenths(room)) { airTime(traits.jumpPower, rise, room) }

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
        val launch = 0.72 * AIR_DRAG + groundPush(friction) + PlayerMotion.SPRINT_JUMP_PUSH
        return maxOf(glide(launch, ticks, friction).distance, steadyHop(ticks, friction).distance)
    }

    /**
     * What a tick of sprinting on ground of [friction] adds to the speed.
     */
    private fun groundPush(friction: Float): Double =
        traits.groundSpeed(friction, isSprinting = true).toDouble() * PlayerMotion.INPUT_FRICTION

    /**
     * The jumps off ground of [friction], or runs off an edge, that are [air] ticks long, by the ticks of their run-up.
     */
    fun takeOffs(friction: Float, air: Int, jumps: Boolean): List<TakeOff> =
        (if (jumps) jumpTakeOffs else dropTakeOffs).getOrPut(friction) {
            List(Bend.LONGEST_AIR + 1) { ticks ->
                List(LONGEST_RUN + 1) { run -> takeOff(friction, run, ticks, jumps) }
            }
        }[air]

    private fun takeOff(friction: Float, run: Int, air: Int, jumps: Boolean): TakeOff {
        var glide = 0.0
        var kept = 1.0
        var push = 0.0
        var gained = 0.0
        for (tick in 0..run) {
            gained += groundPush(friction) + if (jumps && tick == run) PlayerMotion.SPRINT_JUMP_PUSH else 0.0
            glide += kept
            push += gained
            kept *= friction * AIR_DRAG
            gained *= friction * AIR_DRAG
        }
        return TakeOff(glide + kept * carry(air), push + gained * carry(air))
    }

    /**
     * A hop of so many [ticks] off ground of [friction] that is as fast as the one before.
     */
    private fun steadyHop(ticks: Int, friction: Float): Glide {
        val push = groundPush(friction) + PlayerMotion.SPRINT_JUMP_PUSH
        return (1..60).fold(Glide(0.0, 0.0)) { last, _ -> glide(last.speed * AIR_DRAG + push, ticks, friction) }
    }

    /**
     * How far a player gets in [ticks] from when it leaves ground of [friction] at [speed].
     */
    private fun glide(speed: Double, ticks: Int, friction: Float): Glide {
        var step = speed
        var distance = speed
        for (tick in 2..ticks) {
            step = step * (if (tick == 2) friction * AIR_DRAG else AIR_DRAG) + PlayerMotion.SPRINT_AIR_ACCELERATION
            distance += step
        }
        return Glide(distance, step)
    }

    private class Glide(val distance: Double, val speed: Double)

    companion object {
        /**
         * The room above the head where nothing is.
         */
        const val OPEN = 9.0

        private const val LONGEST = 80
        private const val TOLERANCE = 1.0E-6

        /**
         * How much further than its middle a player reaches from one block and onto the other.
         */
        private const val EDGES = 2.1
        private const val MAX_BOUNCE_SPEED = 1.45

        private const val AIR_DRAG = BASE_HORIZONTAL_AIR_DRAG.toDouble()

        /**
         * The longest run-up of a jump.
         */
        const val LONGEST_RUN = 12

        /**
         * How many times its speed a player gets on within so many [ticks] in the air.
         */
        fun carry(ticks: Int): Double = (1.0 - AIR_DRAG.pow(ticks)) / (1.0 - AIR_DRAG)
    }
}
