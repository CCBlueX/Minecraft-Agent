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

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.BlockMap
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ceil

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
    private val open = PriorityQueue(compareBy(Open::total))
    private val maxRise = start.traits.jumpHeight
    private val maxDrop = if (start.traits.mechanics == Mechanics.V1_8) maxFall.toDouble() else maxFall + 0.95
    private val canClimb = start.traits.mechanics != Mechanics.V1_8
    private val clearance = Clearance(terrain, maxRise, canClimb)

    private val minRise = -minOf(ceil(maxDrop).toInt(), DEEPEST_HOP)
    private val maxRiseInt = ceil(maxRise).toInt()

    /**
     * How far any hop may get for each integer rise from [-DEEPEST_HOP] to [maxRiseInt].
     */
    private val reachByRise = DoubleArray(maxRiseInt + DEEPEST_HOP + 1) { index ->
        val rise = index - DEEPEST_HOP
        if (rise < -maxFall) flights.dropReach(-rise.toDouble()) else flights.reach(rise)
    }

    /**
     * Spots that reduce fall damage (slime, bed, hay, honey, climbable), indexed by column for O(1) mid-air checks.
     *
     * @agent gemini-4-neon
     */
    private val cushions = ArrayList<Spot>()
    private val cushionColumns = LongOpenHashSet()

    /**
     * Whether [x] [z] is near a cushion block that can safely absorb a deep fall.
     *
     * @agent gemini-4-neon
     */
    fun isNearCushion(x: Double, z: Double): Boolean =
        cushionColumns.isNotEmpty() && cushionColumns.contains(columnKey(Mth.floor(x) shr 2, Mth.floor(z) shr 2))

    private fun columnKey(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xFFFFFFFFL)

    private val origin = spotAround(start.blockPosition.x, start.blockPosition.y, start.blockPosition.z)
    private val goalCenterX = goal.center.x
    private val goalCenterZ = goal.center.z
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
        seedGoals()
    }

    private fun seedGoals() {
        goals.forEach { spot ->
            val tie = Mth.length(spot.centerX - goalCenterX, spot.centerZ - goalCenterZ) * GOAL_TIE_PACE
            offer(spot, tie.toFloat(), null)
        }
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
        seedGoals()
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

    private fun maxDropTo(to: Spot): Double = when {
        to.fallScale <= 0f -> DEEPEST_HOP.toDouble()
        to.fallScale < 1f -> minOf(maxDrop / to.fallScale, DEEPEST_HOP.toDouble())
        else -> maxDrop
    }

    private fun expand(to: Spot) {
        val dropLimit = maxDropTo(to)
        val lowestRise = -minOf(ceil(dropLimit).toInt(), DEEPEST_HOP)
        for (rise in lowestRise..maxRiseInt) expandRise(to, rise, dropLimit)
        expandBounce(to, dropLimit)
        if (canClimb && to.isClimbable) expandClimb(to)
    }

    private fun expandBounce(to: Spot, dropLimit: Double) {
        clearance.forEachBounceBelow(x = to.x, y = to.y, z = to.z, maxRiseInt = maxRiseInt) { bx, by, bz ->
            offerBounceFrom(to = to, bx = bx, by = by + 1, bz = bz, dropLimit = dropLimit)
            offerBounceFrom(to = to, bx = bx, by = by, bz = bz, dropLimit = dropLimit)
        }
    }

    private fun offerBounceFrom(to: Spot, bx: Int, by: Int, bz: Int, dropLimit: Double) {
        val rise = to.y - by
        if (rise <= maxRiseInt || rise > Clearance.MAX_BOUNCE_RISE) return
        val from = spotAt(bx, by, bz)
        if (from == null || from.isDone || from.bounce <= 0f) return
        val topRise = to.top - from.top
        if (topRise <= maxRise || topRise > Clearance.MAX_BOUNCE_RISE) return
        val offset = Clearance.Offset(to.x - bx, to.z - bz)
        val left = to.left + from.delay + ticks(from, to, offset.distance, dropLimit)
        if (left < from.left && clearance.canReach(from, to, offset, dropLimit)) {
            offer(from, left, to)
        }
    }

    private fun expandClimb(to: Spot) {
        spotAt(to.x, to.y - 1, to.z)?.takeIf { !it.isDone }?.let { below ->
            val left = to.left + below.delay + CLIMB_UP_TICKS
            if (left < below.left) offer(below, left, to)
        }
        spotAt(to.x, to.y + 1, to.z)?.takeIf { !it.isDone }?.let { above ->
            val left = to.left + above.delay + CLIMB_DOWN_TICKS
            if (left < above.left) offer(above, left, to)
        }
    }

    private fun expandRise(to: Spot, rise: Int, dropLimit: Double) {
        val reach = reachByRise[rise + DEEPEST_HOP]
        val fromY = to.y - rise
        val offsets = Clearance.OFFSETS
        for (i in offsets.indices) {
            val offset = offsets[i]
            if (offset.distance > reach) break
            val from = spotAt(to.x - offset.x, fromY, to.z - offset.z)
            if (from == null || from.isDone) continue
            val topRise = to.top - from.top
            val maxFromRise = if (from.bounce > 0f) Clearance.MAX_BOUNCE_RISE.toDouble() else maxRise
            if (topRise in -dropLimit..maxFromRise) {
                val left = to.left + from.delay + ticks(from, to, offset.distance, dropLimit)
                if (left < from.left && clearance.canReach(from, to, offset, dropLimit)) {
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
        val climbable = canClimb && terrain.isClimbable(x, y, z)
        val top = standTop(x = x, y = y, z = z, at = at, climbable = climbable)
        if (top.isNaN()) return NONE
        val below = terrain.state(x, Mth.floor(top - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5), z).block
        val legacy = terrain.state(x, Mth.floor(top - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2), z).block
        val speed = minOf(at.block.speedFactor, below.speedFactor, if (climbable) CLIMB_SPEED_FACTOR else 1f)
        val fallScale = if (climbable || legacy.`is`(BlockKind.SLIME)) 0f else 1f - legacy.fallDistanceReduction
        val room = clearance.room(x, y, z, top + PlayerMotion.HEIGHT)
        val spot = Spot(
            x = x, y = y, z = z, top = top, room = room, friction = below.friction,
            speedFactor = speed, bounce = legacy.bounceRestitution, fallScale = fallScale, isClimbable = climbable,
        )
        if (fallScale < 1f) registerCushion(spot)
        return spot
    }

    private fun standTop(x: Int, y: Int, z: Int, at: BlockState, climbable: Boolean): Double {
        if (!climbable && at.isAir && terrain.state(x, y - 1, z).isAir) return Double.NaN
        if (!at.fluidState.isEmpty) return Double.NaN
        val top = terrain.standHeight(x, y, z)
        if (!top.isNaN()) return top
        val clearClimb = climbable && terrain.isClear(terrain.box(x + 0.5, y.toDouble(), z + 0.5))
        return if (clearClimb) y.toDouble() else Double.NaN
    }

    private fun registerCushion(spot: Spot) {
        cushions.add(spot)
        val cx = spot.x shr 2
        val cz = spot.z shr 2
        for (dx in -2..2) for (dz in -2..2) cushionColumns.add(columnKey(cx + dx, cz + dz))
    }

    /**
     * The ticks of the quickest hop that may get from one spot to the other, or of the part of one a step is.
     */
    private fun ticks(from: Spot, to: Spot, distance: Double, dropLimit: Double): Float {
        val rise = to.top - from.top
        val base = when {
            rise > maxRise -> flights.bounce(distance, rise, from.bounce)
            distance < SHORTEST_HOP && abs(rise) <= PlayerMotion.STEP_HEIGHT ->
                distance * flights.pace(minOf(from.room, to.room), from.friction)
            else -> {
                val toRoom = to.room + rise
                minOf(
                    jumpTicks(from, distance, rise, from.room, dropLimit),
                    jumpTicks(from, distance, rise, if (toRoom >= 0.0) toRoom else from.room, dropLimit),
                    jumpTicks(from, distance, rise, Flights.OPEN, dropLimit),
                    if (rise < 0.0) flights.drop(distance, -rise) else Double.POSITIVE_INFINITY,
                )
            }
        }
        val slow = minOf(from.speedFactor, if (to.isClimbable) CLIMB_SPEED_FACTOR else 1f)
        val scaled = if (slow < 1f) base / maxOf(slow.toDouble(), MIN_SPEED_FACTOR) else base
        return scaled.toFloat()
    }

    private fun jumpTicks(from: Spot, distance: Double, rise: Double, room: Double, dropLimit: Double): Double =
        if (minOf(room, maxRise) - rise <= dropLimit) {
            flights.jump(distance, rise, room, from.friction)
        } else {
            Double.POSITIVE_INFINITY
        }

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
        val highestRise = if (from.bounce > 0f) Clearance.MAX_BOUNCE_RISE else maxRiseInt
        for (rise in minRise..highestRise) {
            val reach = if (rise > maxRiseInt) Clearance.LONGEST_HOP else reachByRise[rise + DEEPEST_HOP]
            addHopsAtRise(from, rise, reach, result)
        }
        if (cushionColumns.contains(columnKey(from.x shr 2, from.z shr 2))) {
            addCushionDrops(from, result)
        }
        return result
    }

    private fun addHopsAtRise(from: Spot, rise: Int, reach: Double, result: MutableList<Spot>) {
        val offsets = Clearance.OFFSETS
        for (i in offsets.indices) {
            val offset = offsets[i]
            if (offset.distance < SHORTEST_HOP) continue
            if (offset.distance > reach) break
            val to = spotAt(from.x + offset.x, from.y + rise, from.z + offset.z) ?: continue
            val dropLimit = maxDropTo(to)
            if (to.left + ticks(from, to, offset.distance, dropLimit) <= from.left + LOSS &&
                clearance.canReach(from, to, offset, dropLimit)
            ) {
                result.add(to)
            }
        }
    }

    private fun addCushionDrops(from: Spot, result: MutableList<Spot>) {
        for (i in cushions.indices) {
            val to = cushions[i]
            val rise = to.y - from.y
            if (rise >= minRise || rise < -DEEPEST_HOP) continue
            val dx = to.x - from.x
            val dz = to.z - from.z
            val distSqr = dx * dx + dz * dz
            if (distSqr < 4 || distSqr > Clearance.LONGEST_HOP * Clearance.LONGEST_HOP) continue
            val dropLimit = maxDropTo(to)
            val offset = Clearance.Offset(dx, dz)
            if (to.left + ticks(from, to, offset.distance, dropLimit) <= from.left + LOSS &&
                clearance.canReach(from, to, offset, dropLimit)
            ) {
                result.add(to)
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

    companion object {
        /**
         * The ticks a block takes at the speed of sprint jumps.
         */
        const val PACE = 2.85
        private const val DETOUR = 30f
        private const val STUCK_DELAY = 30f
        private const val LOSS = 4f
        private const val AHEAD = 2.5
        private const val MIN_SPEED_FACTOR = 0.4
        private const val CLIMB_SPEED_FACTOR = 0.42f
        private const val CLIMB_UP_TICKS = 5.0f
        private const val CLIMB_DOWN_TICKS = 6.7f
        private const val GOAL_TIE_PACE = 1.5
        private const val SHORTEST_HOP = 2.0
        private const val DEEPEST_HOP = 32
        private const val TOLERANCE = 1.0E-4
        private const val FEET_PROBE = 1.0E-3

        private val NONE = Spot(
            x = 0, y = 0, z = 0, top = Double.NaN, room = Double.NaN, friction = 0f, speedFactor = 1f,
        )
    }
}
