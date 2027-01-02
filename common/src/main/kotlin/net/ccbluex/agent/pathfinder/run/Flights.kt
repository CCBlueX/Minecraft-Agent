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

    /**
     * By friction, by the ticks in the air and by those of the run-up.
     */
    private val takeOffs = ConcurrentHashMap<Float, List<List<TakeOff>>>()
    private val dropSpeed = 0.3 * traits.speedModifier

    private fun distances(friction: Float): DoubleArray =
        distances.getOrPut(friction) { DoubleArray(LONGEST + 1) { steadyDistance(it, friction) } }

    /**
     * The ticks a block takes on level ground of [friction] with [room] above the head.
     */
    fun pace(room: Double, friction: Float): Double = jumpTicks(0.0, room).let { it / distances(friction)[it] }

    /**
     * How far any jump gets that lands [rise] blocks higher.
     */
    fun reach(rise: Int): Double = EDGES + distances(Block.highestFriction)[jumpTicks(minOf(rise, 1).toDouble(), OPEN)]

    /**
     * The ticks of a jump [distance] far off ground of [friction] that lands [rise] higher, infinite where it does not
     * get there.
     */
    fun jump(distance: Double, rise: Double, room: Double, friction: Float): Double {
        val ticks = jumpTicks(rise, room)
        val distances = distances(friction)
        return if (ticks == 0 || distance > EDGES + distances[ticks]) {
            Double.POSITIVE_INFINITY
        } else {
            maxOf(ticks.toDouble(), distance * ticks / distances[ticks])
        }
    }

    /**
     * The ticks of a run off the edge [distance] far that lands [fall] lower, infinite where it does not get there.
     */
    fun drop(distance: Double, fall: Double): Double {
        val ticks = drops.getOrPut(sixteenths(fall)) { airTime(PlayerMotion.RESTING.y, -fall, OPEN) }
        return if (ticks == 0 || distance > EDGES + ticks * dropSpeed) {
            Double.POSITIVE_INFINITY
        } else {
            maxOf(ticks.toDouble(), distance * 3.56 / traits.speedModifier)
        }
    }

    /**
     * The ticks of a jump that lands [rise] higher with [room] above the head, 0 where it does not get so high.
     */
    fun jumpTicks(rise: Double, room: Double): Int =
        jumps.getOrPut(sixteenths(rise) * ROOMS + sixteenths(room)) { airTime(traits.jumpPower, rise, room) }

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

    /**
     * What a tick of sprinting on ground of [friction] adds to the speed.
     */
    private fun groundPush(friction: Float): Double = traits.sprintingSpeed.toDouble() * PlayerMotion.INPUT_FRICTION *
        (PlayerMotion.PLAIN_FRICTION.toDouble() / maxOf(friction, PlayerMotion.PLAIN_FRICTION)).pow(3)

    /**
     * The jumps off ground of [friction] that are [air] ticks long, by the ticks of their run-up.
     */
    fun takeOffs(friction: Float, air: Int): List<TakeOff> = takeOffs.getOrPut(friction) {
        List(Bend.LONGEST_AIR + 1) { ticks -> List(LONGEST_RUN + 1) { run -> takeOff(friction, run, ticks) } }
    }[air]

    private fun takeOff(friction: Float, run: Int, air: Int): TakeOff {
        var glide = 0.0
        var kept = 1.0
        var push = 0.0
        var gained = 0.0
        for (tick in 0..run) {
            gained += groundPush(friction) + if (tick == run) JUMP_PUSH else 0.0
            glide += kept
            push += gained
            kept *= friction * AIR_DRAG
            gained *= friction * AIR_DRAG
        }
        return TakeOff(glide + kept * carry(air), push + gained * carry(air))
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

        /**
         * What a sprint jump adds to the speed, and a tick in the air, and how much of it each tick keeps.
         */
        private const val JUMP_PUSH = 0.2
        const val AIR_PUSH = PlayerMotion.SPRINT_AIR_ACCELERATION.toDouble()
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
