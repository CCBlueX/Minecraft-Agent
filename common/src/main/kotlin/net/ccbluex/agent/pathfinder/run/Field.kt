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
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.BlockMap
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.Shapes
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * How many ticks each block a run may land on is away from [goal], searched backwards from there to [start] over all
 * jumps that might be possible. It tells where to try first; which jumps are possible, the simulation shows.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Field(
    private val terrain: Terrain,
    private val start: PlayerMotion,
    goal: NearDestination,
    private val maxFall: Int,
    private val pace: Double = PACE,
) {

    private class Open(val spot: Spot, val total: Float)

    val flights = Flights(start.traits)

    private val spots = BlockMap<Spot>()
    private val allSpots = ArrayList<Spot>()
    private val clearSections = Long2ObjectOpenHashMap<DoubleArray>()
    private val open = PriorityQueue(compareBy(Open::total))
    private val maxRise = start.traits.jumpHeight
    private val maxDrop = if (start.traits.mechanics == Mechanics.V1_8) maxFall.toDouble() else maxFall + 0.95

    private val minRise = -minOf(ceil(maxDrop).toInt(), DEEPEST_HOP)
    private val maxRiseInt = ceil(maxRise).toInt()

    /**
     * How far any hop may get for each integer rise from [minRise] to [maxRiseInt].
     */
    private val maxReach = DoubleArray(maxRiseInt - minRise + 1) { index ->
        val rise = minRise + index
        if (rise < -maxFall) flights.dropReach(maxDrop) else flights.reach(rise)
    }
    private val origin = spotAround(start.blockPosition.x, start.blockPosition.y, start.blockPosition.z)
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
        for (i in allSpots.indices) allSpots[i].reset()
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
        for (rise in minRise..maxRiseInt) expandRise(to, rise)
    }

    private fun expandRise(to: Spot, rise: Int) {
        val reach = maxReach[rise - minRise]
        val fromY = to.y - rise
        for (i in OFFSETS.indices) {
            val offset = OFFSETS[i]
            if (offset.distance > reach) break
            val from = spotAt(to.x - offset.x, fromY, to.z - offset.z)
            if (from == null || from.isDone) continue
            val topRise = to.top - from.top
            if (topRise in -maxDrop..maxRise) {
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
        val ahead = Mth.length(spot.centerX - start.x, spot.centerZ - start.z) * pace
        open += Open(spot, left + ahead.toFloat())
    }

    private fun spotAt(x: Int, y: Int, z: Int): Spot? {
        val spot = spots[x, y, z] ?: newSpot(x, y, z).also {
            spots[x, y, z] = it
            if (it !== NONE) allSpots.add(it)
        }
        return if (spot === NONE) null else spot
    }

    private fun newSpot(x: Int, y: Int, z: Int): Spot {
        val at = terrain.state(x, y, z)
        if (at.isAir && terrain.state(x, y - 1, z).isAir) return NONE
        val top = if (at.fluidState.isEmpty) terrain.standHeight(x, y, z) else Double.NaN
        if (top.isNaN()) return NONE
        val below = terrain.state(x, Mth.floor(top - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5), z).block
        val speed = minOf(at.block.speedFactor, below.speedFactor)
        val room = room(x, y, z, top + PlayerMotion.HEIGHT)
        return Spot(x = x, y = y, z = z, top = top, room = room, friction = below.friction, speedFactor = speed)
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
        val base = if (distance < SHORTEST_HOP && abs(rise) <= PlayerMotion.STEP_HEIGHT) {
            distance * flights.pace(minOf(from.room, to.room), from.friction)
        } else {
            val toRoom = to.room + rise
            minOf(
                jumpTicks(from, distance, rise, from.room),
                jumpTicks(from, distance, rise, if (toRoom >= 0.0) toRoom else from.room),
                jumpTicks(from, distance, rise, Flights.OPEN),
                if (rise < 0.0) flights.drop(distance, -rise) else Double.POSITIVE_INFINITY,
            )
        }
        val scaled = if (from.speedFactor < 1f) base / maxOf(from.speedFactor.toDouble(), MIN_SPEED_FACTOR) else base
        return scaled.toFloat()
    }

    private fun jumpTicks(from: Spot, distance: Double, rise: Double, room: Double): Double =
        if (minOf(room, maxRise) - rise <= maxDrop) {
            flights.jump(distance, rise, room, from.friction)
        } else {
            Double.POSITIVE_INFINITY
        }

    /**
     * Whether a hop from one spot to the other may get past what is in its way: a line, or an arc over it, that bends
     * to the side as a flight can. Down the line drops as a player falls, so it clears the edge it leaves.
     */
    private fun canReach(from: Spot, to: Spot, offset: Offset): Boolean {
        val rise = to.top - from.top
        if (rise > maxRise || rise < -maxDrop) return false
        val samples = Mth.ceil(offset.distance * 2.0)
        var open = ALL_SIDES
        for (sample in 1 until samples) {
            val along = (sample + PAST_BORDER) / samples
            val x = from.centerX + offset.x * along
            val y = from.top + rise * (if (rise < 0.0) along * along else along) + CLEARANCE
            val z = from.centerZ + offset.z * along
            val arc = y + ARC * along * (1.0 - along)
            val allowed = (open or (open shl 1) or (open shr 1)) and ALL_SIDES
            open = openSides(allowed = allowed, x = x, y = y, arc = arc, z = z, offset = offset)
            if (open == 0) return false
        }
        return open != 0
    }

    private fun openSides(allowed: Int, x: Double, y: Double, arc: Double, z: Double, offset: Offset): Int {
        var next = 0
        for (bit in 0 until SIDE_COUNT) {
            val mask = 1 shl bit
            if ((allowed and mask) == 0) continue
            val side = bit - HALF_SIDES
            val sideX = x + offset.sideX * side
            val sideZ = z + offset.sideZ * side
            if (isOpen(sideX, y, sideZ) || isOpen(sideX, arc, sideZ)) next = next or mask
        }
        return next
    }

    /**
     * Whether a player with its feet at [y] fits, above what is lower in that block.
     */
    private fun isOpen(x: Double, y: Double, z: Double): Boolean =
        clearHeight(Mth.floor(x), Mth.floor(y), Mth.floor(z)) <= y

    private fun clearHeight(fx: Int, fy: Int, fz: Int): Double {
        val key = BlockPos.asLong(fx shr 3, fy shr 3, fz shr 3)
        val section = clearSections.get(key) ?: DoubleArray(512) { Double.NaN }.also { clearSections.put(key, it) }
        val index = (fx and 7 shl 6) or (fz and 7 shl 3) or (fy and 7)
        val cached = section[index]
        if (!cached.isNaN()) return cached
        val computed = if (isAirLike(fx, fy, fz) && terrain.isPassable(fx, fy + 1, fz)) {
            fy + terrain.shape(fx, fy, fz).max(Direction.Axis.Y)
        } else {
            Double.POSITIVE_INFINITY
        }
        section[index] = computed
        return computed
    }

    /**
     * Whether a player with its feet in the block moves as in air, not as in a fluid or on a ladder.
     */
    private fun isAirLike(x: Int, y: Int, z: Int): Boolean =
        terrain.state(x, y, z).fluidState.isEmpty && !terrain.isClimbable(x, y, z)

    /**
     * The spot a run landed on as [motion] tells, null where no way goes on.
     */
    fun spotOf(motion: PlayerMotion): Spot? {
        val spot = spotUnder(motion) ?: spotAtMotion(motion)
        return if (spot != null && spot.left < Float.MAX_VALUE) spot else null
    }

    private fun spotAtMotion(motion: PlayerMotion): Spot? {
        val fy = Mth.floor(motion.y + FEET_PROBE)
        val fx = if (motion.hasSupport) motion.supportX else Mth.floor(motion.x)
        val fz = if (motion.hasSupport) motion.supportZ else Mth.floor(motion.z)
        return spotAround(fx, fy, fz)
    }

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
                val spot = spotAt(x, y, z)?.takeIf { abs(it.top - motion.y) < TOLERANCE } ?: continue
                val away = Mth.lengthSquared(spot.centerX - motion.x, spot.centerZ - motion.z)
                if (away < distance) {
                    nearest = spot
                    distance = away
                }
            }
        }
        return nearest
    }

    /**
     * The spot at [x] [y] [z], or the one a step up or down of it, as on the lower half of a stair.
     */
    private fun spotAround(x: Int, y: Int, z: Int): Spot? =
        spotAt(x, y, z) ?: spotAt(x, y + 1, z) ?: spotAt(x, y - 1, z)

    /**
     * The blocks worth a hop from [from]: the next one on the way, on the last its own, and those far enough for a
     * whole hop that are not much of a detour.
     */
    fun targets(from: Spot): List<Spot> =
        from.targets ?: (hops(from) + (from.next ?: from)).distinct().also { from.targets = it }

    private fun hops(from: Spot): List<Spot> {
        val result = ArrayList<Spot>()
        for (rise in minRise..maxRiseInt) {
            val reach = maxReach[rise - minRise]
            for (i in OFFSETS.indices) {
                val offset = OFFSETS[i]
                if (offset.distance < SHORTEST_HOP) continue
                if (offset.distance > reach) break
                val to = spotAt(from.x + offset.x, from.y + rise, from.z + offset.z) ?: continue
                if (to.left + ticks(from, to, offset.distance) <= from.left + LOSS && canReach(from, to, offset)) {
                    result.add(to)
                }
            }
        }
        return result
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

    companion object {
        /**
         * The ticks a block takes at the speed of sprint jumps.
         */
        const val PACE = 2.85
        private const val DETOUR = 30f
        private const val STUCK_DELAY = 30f
        private const val LOSS = 4f
        private const val AHEAD = 2.5
        private const val CLEARANCE = 0.7
        private const val ARC = 2.4
        private const val MIN_SPEED_FACTOR = 0.4

        /**
         * How many times [SIDE] blocks beside the line between two spots a hop from one to the other may be.
         */
        private const val HALF_SIDES = 3
        private const val SIDE_COUNT = HALF_SIDES * 2 + 1
        private const val ALL_SIDES = (1 shl SIDE_COUNT) - 1
        private const val SIDE = 0.21
        private const val SHORTEST_HOP = 2.0
        private const val LONGEST_HOP = 9.2
        private const val DEEPEST_HOP = 32

        /**
         * Puts a point right on the border of two blocks into the further one, whichever way the hop goes.
         */
        private const val PAST_BORDER = 1.0E-6
        private const val TOLERANCE = 1.0E-4
        private const val FEET_PROBE = 1.0E-3

        private val NONE = Spot(
            x = 0, y = 0, z = 0, top = Double.NaN, room = Double.NaN, friction = 0f, speedFactor = 1f,
        )

        private val OFFSETS = buildList {
            for (x in -9..9) for (z in -9..9) add(Offset(x, z))
            removeIf { it.distance == 0.0 || it.distance > LONGEST_HOP }
            sortBy(Offset::distance)
        }
    }
}
