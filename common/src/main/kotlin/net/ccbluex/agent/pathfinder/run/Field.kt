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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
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
    private val waterScale: Double = 1.0,
) {

    private class Open(val spot: Spot, val total: Float)

    val flights = Flights(start.traits)

    private val open = PriorityQueue(compareBy(Open::total))
    private val maxRise = start.traits.jumpHeight
    private val maxDrop = if (start.traits.mechanics == Mechanics.V1_8) maxFall.toDouble() else maxFall + 0.95
    private val canClimb = start.traits.mechanics != Mechanics.V1_8
    private val canSwim = start.traits.mechanics != Mechanics.V1_8
    private val clearance = Clearance(terrain, maxRise, canClimb, canSwim)
    private val spots = Spots(terrain, clearance, canClimb, canSwim)

    private val minRise = -minOf(ceil(maxDrop).toInt(), DEEPEST_HOP)
    private val maxRiseInt = ceil(maxRise).toInt()
    private val reachByRise = DoubleArray(maxRiseInt + DEEPEST_HOP + 1) { index ->
        val rise = index - DEEPEST_HOP
        if (rise < -maxFall) {
            minOf(flights.dropReach(-rise.toDouble()), Clearance.CUSHION_DROP_REACH)
        } else {
            flights.reach(rise)
        }
    }

    private val origin = spots.around(start.blockPosition.x, start.blockPosition.y, start.blockPosition.z)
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

    /**
     * Whether ([x], [z]) is near a cushion block that can safely absorb a deep fall.
     *
     * @agent gemini-4-neon
     */
    fun isNearCushion(x: Double, z: Double): Boolean = spots.cushions.isNear(x, z)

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
            .filter(goal::isGoal).mapNotNull { spots.at(it.x, it.y, it.z) }.toList()
    }

    /**
     * Searches again for a way around the spots a run got [stuck] on, or over them where any other takes much longer.
     */
    fun avoid(stuck: List<Spot>) {
        stuck.forEach { it.delay += STUCK_DELAY }
        spots.resetAll()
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
        to.isWater && !to.isSurfaceWater -> maxDrop
        to.isWater -> if (isDeepWaterTarget(to)) WATER_DEEP_DROP.toDouble() else maxDrop
        to.isClimbable && !isClimbCatchTarget(to) -> maxDrop
        to.fallScale <= 0f -> DEEPEST_HOP.toDouble()
        to.fallScale < 1f -> minOf(maxDrop / to.fallScale, DEEPEST_HOP.toDouble())
        else -> maxDrop
    }

    private fun isDeepWaterTarget(to: Spot): Boolean =
        ((to.x and 1) == 0 && (to.z and 1) == 0) && terrain.state(to.x, to.y + 1, to.z).isAir

    private fun isClimbCatchTarget(to: Spot): Boolean =
        !terrain.isPassable(to.x, to.y - 1, to.z) || !terrain.isPassable(to.x, to.y - 2, to.z)

    private fun expand(to: Spot) {
        if (to.isWater && !to.isSurfaceWater) {
            expandWater(to)
            return
        }
        val dropLimit = maxDropTo(to)
        val lowestRise = if (to.isWater && !to.isBubbleUp && !isDeepWaterTarget(to)) {
            -1
        } else {
            -minOf(ceil(dropLimit).toInt(), DEEPEST_HOP)
        }
        for (rise in lowestRise..maxRiseInt) expandRise(to, rise, dropLimit)
        expandBounce(to, dropLimit)
        if (canClimb && to.isClimbable) expandClimb(to)
        if (canSwim && to.isWater) expandWater(to)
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
        val from = spots.at(bx, by, bz)
        if (from == null || from.isDone || (from.bounce <= 0f && !from.isBubbleUp)) return
        val topRise = to.top - from.top
        if (topRise <= maxRise || topRise > Clearance.MAX_BOUNCE_RISE) return
        val offset = Clearance.Offset(to.x - bx, to.z - bz)
        val left = to.left + from.delay + ticks(from, to, offset.distance, dropLimit)
        if (left < from.left && clearance.canReach(from, to, offset, dropLimit)) offer(from, left, to)
    }

    private fun expandClimb(to: Spot) {
        offerVertical(to, to.y - 1, CLIMB_UP_TICKS, waterOnly = false)
        offerVertical(to, to.y + 1, CLIMB_DOWN_TICKS, waterOnly = false)
    }

    private fun expandWater(to: Spot) {
        val upStep = if (to.isBubbleUp) BUBBLE_UP_TICKS else (SWIM_UP_TICKS * waterScale).toFloat()
        spots.at(to.x, to.y - 1, to.z)?.takeIf { !it.isDone && it.isWater }?.let { below ->
            val step = if (below.isBubbleUp) BUBBLE_UP_TICKS else upStep
            val left = to.left + below.delay + step
            if (left < below.left) offer(below, left, to)
        }
        offerVertical(to, to.y + 1, (SWIM_DOWN_TICKS * waterScale).toFloat(), waterOnly = true)
        expandWaterSides(to)
    }

    private fun expandWaterSides(to: Spot) {
        for (i in 0 until 4) {
            val nx = to.x + CARDINAL_DX[i]
            val nz = to.z + CARDINAL_DZ[i]
            val from = spots.at(nx, to.y, nz)
                ?: (if (!to.isSurfaceWater) spots.at(nx, to.y - 1, nz) else null)
                ?: continue
            if (from.isDone) continue
            val step = when {
                from.isWater -> SWIM_SIDE_TICKS * waterScale
                !to.isSurfaceWater && to.top - from.top in -maxDrop..maxRise -> WATER_ENTRY_TICKS * waterScale
                else -> continue
            }.toFloat()
            val left = to.left + from.delay + step
            if (left < from.left) offer(from, left, to)
        }
    }

    private fun offerVertical(to: Spot, fromY: Int, step: Float, waterOnly: Boolean) {
        val from = spots.at(to.x, fromY, to.z) ?: return
        if (from.isDone || (waterOnly && !from.isWater)) return
        val left = to.left + from.delay + step
        if (left < from.left) offer(from, left, to)
    }

    private fun expandRise(to: Spot, rise: Int, dropLimit: Double) {
        val baseReach = reachByRise[rise + DEEPEST_HOP]
        val reach = if (rise < -maxFall && to.isWater) minOf(baseReach, WATER_DEEP_REACH) else baseReach
        val fromY = to.y - rise
        val deep = rise < -maxFall && reach > Clearance.LONGEST_HOP && !to.isWater
        val offsets = if (deep) Clearance.DEEP_OFFSETS else Clearance.OFFSETS
        for (i in offsets.indices) {
            val offset = offsets[i]
            if (offset.distance > reach) break
            val from = spots.at(to.x - offset.x, fromY, to.z - offset.z)
            if (from != null && !from.isDone) offerRise(from, to, offset, dropLimit)
        }
    }

    private fun offerRise(from: Spot, to: Spot, offset: Clearance.Offset, dropLimit: Double) {
        if (from.isWater && (to.isWater || (!from.isBubbleUp && offset.distance > WATER_EXIT_REACH))) return
        val topRise = to.top - from.top
        val maxFromRise = when {
            from.bounce > 0f || from.isBubbleUp -> Clearance.MAX_BOUNCE_RISE.toDouble()
            from.isWater -> WATER_EXIT_RISE
            else -> maxRise
        }
        if (topRise !in -dropLimit..maxFromRise) return
        val left = to.left + from.delay + ticks(from, to, offset.distance, dropLimit)
        if (left < from.left && clearance.canReach(from, to, offset, dropLimit)) offer(from, left, to)
    }

    private fun offer(spot: Spot, left: Float, next: Spot?) {
        spot.left = left
        spot.next = next
        val ahead = Mth.length(spot.centerX - start.x, spot.centerZ - start.z) * pace
        open += Open(spot, left + ahead.toFloat())
    }

    /**
     * The ticks of the quickest hop that may get from one spot to the other, or of the part of one a step is.
     */
    private fun ticks(from: Spot, to: Spot, distance: Double, dropLimit: Double): Float {
        val rise = to.top - from.top
        val base = when {
            rise > maxRise -> flights.bounce(distance, rise, if (from.isBubbleUp) 1f else from.bounce)
            distance < SHORTEST_HOP && abs(rise) <= PlayerMotion.STEP_HEIGHT ->
                distance * flights.pace(minOf(from.room, to.room), from.friction)
            else -> {
                val toRoom = to.room + rise
                minOf(
                    jumpTicks(from = from, distance = distance, rise = rise, room = from.room, dropLimit = dropLimit),
                    jumpTicks(
                        from = from, distance = distance, rise = rise,
                        room = if (toRoom >= 0.0) toRoom else from.room, dropLimit = dropLimit,
                    ),
                    jumpTicks(
                        from = from, distance = distance, rise = rise, room = Flights.OPEN, dropLimit = dropLimit,
                    ),
                    if (rise < 0.0) flights.drop(distance, -rise) else Double.POSITIVE_INFINITY,
                )
            }
        }
        val slow = from.speedFactor
        val scaled = if (slow < 1f) base / maxOf(slow.toDouble(), MIN_SPEED_FACTOR) else base
        val extra = when {
            from.isWater && !to.isWater && rise > 0.5 -> WATER_EXIT_RISE_TICKS * waterScale
            !from.isWater && to.isWater -> WATER_ENTRY_TICKS * waterScale
            else -> 0.0
        }
        return (scaled + extra).toFloat()
    }

    private fun jumpTicks(from: Spot, distance: Double, rise: Double, room: Double, dropLimit: Double): Double {
        if (minOf(room, maxRise) - rise > dropLimit) return Double.POSITIVE_INFINITY
        val base = flights.jump(distance, rise, room, from.friction, boosted = from.canIceBoost)
        if (from.launchFriction <= from.friction) return base
        return minOf(base, flights.jump(distance, rise, room, from.launchFriction, boosted = from.canIceBoost))
    }

    /**
     * The spot a run landed on as [motion] tells, null where no way goes on.
     */
    fun spotOf(motion: PlayerMotion): Spot? = spots.of(motion)

    /**
     * The blocks worth a hop from [from]: the next one on the way, on the last its own, and those far enough for a
     * whole hop that are not much of a detour.
     */
    fun targets(from: Spot): List<Spot> =
        from.targets ?: (hops(from) + (from.next ?: from)).distinct().also { from.targets = it }

    private fun hops(from: Spot): List<Spot> {
        val result = ArrayList<Spot>()
        val highestRise = if (from.bounce > 0f || from.isBubbleUp) Clearance.MAX_BOUNCE_RISE else maxRiseInt
        for (rise in minRise..highestRise) {
            val reach = if (rise > maxRiseInt) Clearance.LONGEST_HOP else reachByRise[rise + DEEPEST_HOP]
            addHopsAtRise(from, rise, reach, result)
        }
        spots.cushions.forEachNear(from.x, from.z) { to -> addCushionDrop(from, to, result) }
        return result
    }

    private fun addHopsAtRise(from: Spot, rise: Int, reach: Double, result: MutableList<Spot>) {
        val offsets = Clearance.OFFSETS
        for (i in offsets.indices) {
            val offset = offsets[i]
            if (offset.distance < SHORTEST_HOP && !(rise == 0 && (from.canIceBoost || from.room < 0.55))) continue
            if (offset.distance > reach) break
            val to = spots.at(from.x + offset.x, from.y + rise, from.z + offset.z) ?: continue
            val dropLimit = maxDropTo(to)
            if (to.left + ticks(from, to, offset.distance, dropLimit) <= from.left + LOSS &&
                clearance.canReach(from, to, offset, dropLimit)
            ) {
                result.add(to)
            }
        }
    }

    private fun addCushionDrop(from: Spot, to: Spot, result: MutableList<Spot>) {
        val rise = to.y - from.y
        if (rise >= minRise || rise < -DEEPEST_HOP) return
        val dx = to.x - from.x
        val dz = to.z - from.z
        val distSqr = dx * dx + dz * dz
        val maxSqr = (Clearance.CUSHION_DROP_REACH * Clearance.CUSHION_DROP_REACH).toInt()
        if (distSqr < 4 || distSqr > maxSqr) return
        val dropLimit = maxDropTo(to)
        val offset = Clearance.Offset(dx, dz)
        if (to.left + ticks(from, to, offset.distance, dropLimit) <= from.left + LOSS &&
            clearance.canReach(from, to, offset, dropLimit)
        ) {
            result.add(to)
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
        const val PACE = 2.85
        private const val DETOUR = 30f
        private const val STUCK_DELAY = 30f
        private const val LOSS = 4f
        private const val AHEAD = 2.5
        private const val MIN_SPEED_FACTOR = 0.25
        private const val WATER_ENTRY_TICKS = 4.0
        private const val WATER_EXIT_RISE_TICKS = 5.0
        private const val WATER_EXIT_REACH = 1.6
        private const val WATER_EXIT_RISE = 1.05
        private const val CLIMB_UP_TICKS = 5.0f
        private const val CLIMB_DOWN_TICKS = 6.7f
        private const val BUBBLE_UP_TICKS = 1.6f
        private const val SWIM_UP_TICKS = 8.5f
        private const val SWIM_DOWN_TICKS = 6.0f
        private const val SWIM_SIDE_TICKS = 10.0f
        private const val GOAL_TIE_PACE = 1.5
        private const val SHORTEST_HOP = 2.0
        private const val DEEPEST_HOP = 32
        private const val WATER_DEEP_DROP = 12
        private const val WATER_DEEP_REACH = 7.0
        private val CARDINAL_DX = intArrayOf(1, -1, 0, 0)
        private val CARDINAL_DZ = intArrayOf(0, 0, 1, -1)
    }
}
