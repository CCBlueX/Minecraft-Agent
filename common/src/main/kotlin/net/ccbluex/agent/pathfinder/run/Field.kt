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

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.block.Shapes
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * A block of [friction] to land on, standing at [top] with [room] above the head, about [left] ticks from the goal by
 * way of [next].
 *
 * @agent claude-opus-5-6
 */
internal class Spot(
    val x: Int,
    val y: Int,
    val z: Int,
    val top: Double,
    val room: Double,
    val friction: Float,
) {
    val centerX = x + 0.5
    val centerZ = z + 0.5
    var left = Float.MAX_VALUE
    var next: Spot? = null
    var isDone = false

    @Volatile
    var targets: List<Spot>? = null

    /**
     * Ticks the way on from here takes longer than its hops tell, as a run got stuck here.
     */
    var delay = 0f

    fun reset() {
        left = Float.MAX_VALUE
        next = null
        isDone = false
        targets = null
    }
}

/**
 * How many ticks each block a run may land on is away from [goal], searched backwards from there to [start] over all
 * jumps that might be possible. It tells where to try first; which jumps are possible, the simulation shows. Once it
 * [isDone], any thread may ask it.
 *
 * @agent claude-opus-5-6
 */
internal class Field(
    private val terrain: Terrain,
    private val start: PlayerMotion,
    goal: NearDestination,
    private val maxFall: Int,
    private val ground: Ground?,
) {

    private class Open(val spot: Spot, val total: Float)

    val flights = Flights(start.traits)

    private val spots = Long2ObjectOpenHashMap<Spot>()
    private val open = PriorityQueue(compareBy(Open::total))
    private val maxRise = start.traits.jumpHeight

    /**
     * How many blocks higher a hop may land, each with how far it may get.
     */
    private val rises = (-minOf(maxFall, DEEPEST_HOP)..ceil(maxRise).toInt()).associateWith(flights::reach)
    private val origin = spotAround(start.blockPosition, ::spotAt)
    private val goals = goalSpots(goal)

    /**
     * Whether the blocks around the way from the start are known, or there is none.
     */
    var isDone = false
        private set

    /**
     * About how many ticks the whole run takes, [Float.MAX_VALUE] while no way is known.
     */
    val ticks: Float
        get() = origin?.left ?: Float.MAX_VALUE

    init {
        goals.forEach { offer(it, 0f, null) }
    }

    private fun goalSpots(goal: NearDestination): List<Spot> {
        val radius = ceil(goal.radius)
        val lowest = BlockPos.containing(goal.center.add(-radius, -radius, -radius))
        val highest = BlockPos.containing(goal.center.add(radius, radius, radius))
        return BlockPos.betweenClosed(lowest, highest).asSequence()
            .filter(goal::isGoal).mapNotNull { spotAt(it.x, it.y, it.z) }.toList()
    }

    /**
     * Searches again for a way around the spots a run got [stuck] on, or over them where any other takes much longer.
     */
    fun avoid(stuck: List<Spot>) {
        stuck.forEach { it.delay += STUCK_DELAY }
        spots.values.forEach(Spot::reset)
        open.clear()
        isDone = false
        goals.forEach { offer(it, 0f, null) }
    }

    /**
     * Goes on with the most promising spot.
     */
    fun advance() {
        val entry = open.poll()
        if (entry == null || entry.total > ticks + DETOUR) {
            isDone = true
        } else if (!entry.spot.isDone) {
            entry.spot.isDone = true
            expand(entry.spot)
        }
    }

    private fun expand(to: Spot) {
        for ((rise, reach) in rises) {
            for (offset in OFFSETS) {
                if (offset.distance > reach) break
                val from = spotAt(to.x - offset.x, to.y - rise, to.z - offset.z)?.takeUnless { it.isDone } ?: continue
                val left = to.left + from.delay + ticks(from, to, offset.distance)
                if (left < from.left && canReach(from, to, offset)) {
                    offer(from, left, to)
                }
            }
        }
    }

    private fun offer(spot: Spot, left: Float, next: Spot?) {
        spot.left = left
        spot.next = next
        val ahead = Mth.length(spot.centerX - start.x, spot.centerZ - start.z) * PACE
        open += Open(spot, left + ahead.toFloat())
    }

    private fun spotAt(x: Int, y: Int, z: Int): Spot? {
        val key = BlockPos.asLong(x, y, z)
        val spot = spots.get(key) ?: newSpot(x, y, z).also { spots.put(key, it) }
        return spot.takeUnless { it === NONE }
    }

    private fun knownAt(x: Int, y: Int, z: Int): Spot? =
        spots.get(BlockPos.asLong(x, y, z)).takeUnless { it === NONE }

    private fun newSpot(x: Int, y: Int, z: Int): Spot {
        val top = if (terrain.state(x, y, z).fluidState.isEmpty) terrain.standHeight(x, y, z) else Double.NaN
        if (top.isNaN()) {
            return NONE
        }
        val friction = terrain.state(x, Mth.floor(top - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5), z).block.friction
        return Spot(x, y, z, top, room(x, y, z, top + PlayerMotion.HEIGHT), friction)
    }

    /**
     * How far it is from [head] up to the next block over [x] [y] [z].
     */
    private fun room(x: Int, y: Int, z: Int, head: Double): Double {
        for (above in y + 1..Mth.floor(head + maxRise)) {
            val shape = terrain.shape(x, above, z)
            val room = above + shape.min(Direction.Axis.Y) - head
            if (!shape.isEmpty && room > -Shapes.EPSILON) {
                return maxOf(room, 0.0)
            }
        }
        return Flights.OPEN
    }

    /**
     * The ticks of the quickest hop that may get from one spot to the other, or of the part of one a step is.
     */
    private fun ticks(from: Spot, to: Spot, distance: Double): Float {
        val rise = to.top - from.top
        val room = to.room + rise
        val ticks = if (distance < SHORTEST_HOP && abs(rise) <= PlayerMotion.STEP_HEIGHT) {
            distance * flights.pace(minOf(from.room, to.room), from.friction)
        } else {
            minOf(
                flights.jump(distance, rise, from.room, from.friction),
                flights.jump(distance, rise, if (room >= 0.0) room else from.room, from.friction),
                flights.jump(distance, rise, Flights.OPEN, from.friction),
                if (rise < 0.0) flights.drop(distance, -rise) else Double.POSITIVE_INFINITY,
            )
        }
        return ticks.toFloat()
    }

    /**
     * Whether a hop from one spot to the other may get past what is in its way: a line, or an arc over it, that bends
     * to the side as a flight can. Down the line drops as a player falls, so it clears the edge it leaves.
     */
    private fun canReach(from: Spot, to: Spot, offset: Offset): Boolean {
        val rise = to.top - from.top
        if (rise > maxRise || rise < -maxFall) {
            return false
        }
        val samples = Mth.ceil(offset.distance * 2.0)
        var open = SIDES.toList()
        for (sample in 1 until samples) {
            val along = (sample + PAST_BORDER) / samples
            val x = from.centerX + offset.x * along
            val y = from.top + rise * (if (rise < 0.0) along * along else along) + CLEARANCE
            val z = from.centerZ + offset.z * along
            val arc = y + ARC * along * (1.0 - along)
            open = SIDES.filter { side ->
                val sideX = x + offset.sideX * side
                val sideZ = z + offset.sideZ * side
                open.any { abs(it - side) <= 1 } && (isOpen(sideX, y, sideZ) || isOpen(sideX, arc, sideZ))
            }
        }
        return open.isNotEmpty()
    }

    /**
     * Whether a player with its feet at [y] fits, above what is lower in that block.
     */
    private fun isOpen(x: Double, y: Double, z: Double): Boolean {
        val feet = BlockPos.containing(x, y, z)
        return isAirLike(feet.x, feet.y, feet.z) && terrain.isPassable(feet.x, feet.y + 1, feet.z) &&
            feet.y + terrain.shape(feet.x, feet.y, feet.z).max(Direction.Axis.Y) <= y &&
            ground?.isBelow(x, y, z) != false
    }

    /**
     * Whether a player with its feet in the block moves as in air, not as in a fluid or on a ladder.
     */
    private fun isAirLike(x: Int, y: Int, z: Int): Boolean =
        terrain.state(x, y, z).fluidState.isEmpty && !terrain.isClimbable(x, y, z)

    /**
     * The spot a run landed on as [motion] tells, null where no way goes on.
     */
    fun spotOf(motion: PlayerMotion): Spot? =
        (spotUnder(motion) ?: spotAround(motion.blockPosition, ::knownAt))?.takeIf { it.left < Float.MAX_VALUE }

    /**
     * The spot [motion] stands on top of, of several the one whose middle is nearest.
     */
    private fun spotUnder(motion: PlayerMotion): Spot? {
        val reach = PlayerMotion.HALF_WIDTH - TOLERANCE
        val y = Mth.floor(motion.y + TOLERANCE)
        var nearest: Spot? = null
        var distance = Double.MAX_VALUE
        for (x in Mth.floor(motion.x - reach)..Mth.floor(motion.x + reach)) {
            for (z in Mth.floor(motion.z - reach)..Mth.floor(motion.z + reach)) {
                val spot = knownAt(x, y, z)?.takeIf { abs(it.top - motion.y) < TOLERANCE } ?: continue
                val away = Mth.length(spot.centerX - motion.x, spot.centerZ - motion.z)
                if (away < distance) {
                    nearest = spot
                    distance = away
                }
            }
        }
        return nearest
    }

    /**
     * The spot at [feet], or the one a step up or down of it, as on the lower half of a stair.
     */
    private inline fun spotAround(feet: BlockPos, spotAt: (x: Int, y: Int, z: Int) -> Spot?): Spot? =
        spotAt(feet.x, feet.y, feet.z) ?: spotAt(feet.x, feet.y + 1, feet.z) ?: spotAt(feet.x, feet.y - 1, feet.z)

    /**
     * The blocks worth a hop from [from]: the next one on the way, on the last its own, and those far enough for a
     * whole hop that are not much of a detour.
     */
    fun targets(from: Spot): List<Spot> = from.targets ?: synchronized(this) {
        from.targets ?: (hops(from) + (from.next ?: from)).distinct().also { from.targets = it }
    }

    private fun hops(from: Spot) = rises.flatMap { (rise, reach) ->
        OFFSETS.filter { it.distance in SHORTEST_HOP..reach }.mapNotNull { offset ->
            knownAt(from.x + offset.x, from.y + rise, from.z + offset.z)?.takeIf {
                it.left + ticks(from, it, offset.distance) <= from.left + LOSS && canReach(from, it, offset)
            }
        }
    }

    /**
     * The ticks left from [motion], fewer the faster it already moves the right way; null where no way goes on.
     */
    fun left(motion: PlayerMotion): Float? {
        val spot = spotOf(motion) ?: return null
        val target = generateSequence(spot) { it.next }
            .firstOrNull { Mth.length(it.centerX - motion.x, it.centerZ - motion.z) >= AHEAD } ?: return spot.left
        val x = target.centerX - motion.x
        val z = target.centerZ - motion.z
        val distance = Mth.length(x, z)
        val speed = (motion.deltaX * x + motion.deltaZ * z) / distance
        val pace = (spot.left - target.left) / Mth.length(target.centerX - spot.centerX, target.centerZ - spot.centerZ)
        return target.left + ((distance - speed * Lane.SPEED_WORTH) * pace).toFloat()
    }

    private class Offset(val x: Int, val z: Int) {
        val distance = sqrt((x * x + z * z).toDouble())
        val sideX = z / distance * SIDE
        val sideZ = -x / distance * SIDE
    }

    private companion object {
        /**
         * The ticks a block takes at the speed of sprint jumps.
         */
        const val PACE = 2.85
        const val DETOUR = 30f
        const val STUCK_DELAY = 30f
        const val LOSS = 4f
        const val AHEAD = 2.5
        const val CLEARANCE = 0.7
        const val ARC = 2.4

        /**
         * How many times [SIDE] blocks beside the line between two spots a hop from one to the other may be.
         */
        val SIDES = -3..3
        const val SIDE = 0.21
        const val SHORTEST_HOP = 2.0
        const val LONGEST_HOP = 9.2
        const val DEEPEST_HOP = 32

        /**
         * Puts a point right on the border of two blocks into the further one, whichever way the hop goes.
         */
        const val PAST_BORDER = 1.0E-6
        const val TOLERANCE = 1.0E-4

        val NONE = Spot(0, 0, 0, Double.NaN, Double.NaN, 0f)

        val OFFSETS = buildList {
            for (x in -9..9) {
                for (z in -9..9) {
                    add(Offset(x, z))
                }
            }
            removeIf { it.distance == 0.0 || it.distance > LONGEST_HOP }
            sortBy(Offset::distance)
        }
    }
}
