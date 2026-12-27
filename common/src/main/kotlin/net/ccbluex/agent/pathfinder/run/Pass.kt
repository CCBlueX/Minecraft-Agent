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

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.simulation.PlayerMotion
import java.util.SplittableRandom
import java.util.TreeMap
import kotlin.math.abs

/**
 * One sweep over the ticks of a run: from the landings of each tick that look best it tries hops, simulated to where
 * they land. Without a [best] run yet it finds its way by the [Field], else it stays around that run and never gets
 * slower.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Pass(
    private val course: Course,
    private val best: Run?,
    private val random: SplittableRandom,
    laneWidth: Double = Lane.WIDTH,
    laneHeight: Double = Lane.HEIGHT,
) {

    private class Bucket {
        val list = ArrayList<Landing>()
        var minTotal = Float.MAX_VALUE

        fun add(landing: Landing) {
            list.add(landing)
            val total = landing.total
            if (total < minTotal) minTotal = total
        }
    }

    private val lane = best?.let { Lane(it, laneWidth, laneHeight) }
    private val landings = TreeMap<Int, Bucket>()
    private var end: Landing? = null
    private val reached = HashSet<Spot>()
    private var closest = Float.MAX_VALUE
    private var closestTick = 0
    private var simulated = 0

    /**
     * Number of player-motion ticks simulated in this pass so far.
     *
     * @agent gemini-4-neon
     */
    val simulatedTicks: Int
        get() = simulated

    private val aim = Aim(course.field.flights, course.deepestFall, course.start.motion.traits.jumpHeight, random)
    private val scratch = course.start.copy()

    private val width = if (best == null) 40 else 120
    private val perArea = if (best == null) 12 else width
    private val perBlock = if (best == null) 4 else 40
    private val slack = if (best == null) 10f else 6f

    /**
     * The ticks no run is expected to get below. A landing that promises more is likely a dead end, so it does not
     * decide which others are given up.
     */
    private val leastTotal = if (best == null) 0f else best.ticks.size - Lane.SPEED_WORTH.toFloat() - MOST_GAIN

    init {
        val hop = Hop.none(course.start.yRot)
        val index = if (best == null || best.landings.size < 2) -1 else 0
        val first = Bucket()
        first.add(Landing(from = null, hop = hop, runner = course.start, tick = 0, place = 0, left = 0f, index = index))
        landings[0] = first
    }

    /**
     * The quickest run found, null without one.
     */
    val run: Run?
        get() = end?.let(::Run)

    /**
     * The blocks closest to the goal that were landed on, where a pass without a [run] got stuck.
     */
    val stuck: List<Spot>
        get() = reached.filter { it.left <= closest + STUCK_RANGE }

    /**
     * Goes on with the next tick something landed in; false once no run can get quicker any more, or none gets closer
     * to the goal.
     */
    fun advance(): Boolean {
        val entry = landings.pollFirstEntry() ?: return false
        val tick = entry.key
        val bucket = entry.value
        if (tick >= (end?.tick ?: Int.MAX_VALUE) || best == null && tick > closestTick + PATIENCE) {
            return false
        }
        var bestSoon = bucket.minTotal
        for (soon in landings.headMap(tick + HORIZON).values) {
            if (soon.minTotal < bestSoon) bestSoon = soon.minTotal
        }
        val slowest = maxOf(bestSoon, leastTotal) + slack
        val expansions = select(bucket.list, slowest).map(::Expansion)
        expansions.forEach { it.spot?.let { spot -> reach(spot, tick) } }
        when {
            tick == 0 -> expansions.forEach { it.expand(ticks = 56_000) }
            best == null -> expansions.forEach { it.expand(ticks = 448) }
            else -> expandBest(expansions)
        }
        return true
    }

    /**
     * Tries a few hops from all of them, then more from those whose hops got furthest.
     */
    private fun expandBest(expansions: List<Expansion>) {
        var open = expansions
        val stages = if ((best?.ticks?.size ?: 0) >= LONG_RUN_TICKS) LONG_STAGES else STAGES
        for ((count, ticks) in stages) {
            open = open.sortedWith(compareBy({ it.from.index < 0 }, { it.good?.total ?: Float.MAX_VALUE })).take(count)
            open.forEach { it.expand(ticks) }
        }
    }

    private fun reach(spot: Spot, tick: Int) {
        reached += spot
        if (spot.left < closest) {
            closest = spot.left
            closestTick = tick
        }
    }

    /**
     * The best of [landed], the one of the known run always: none much like another, few on the same block, and not
     * all in the same area, so that other ways stay open.
     */
    private fun select(landed: List<Landing>, slowest: Float): List<Landing> {
        val sorted = landed.sortedWith(compareBy({ it.index < 0 }, Landing::left))
        val states = LongOpenHashSet(width * 2)
        val blocks = Long2IntOpenHashMap(width * 2)
        val areas = Long2IntOpenHashMap(width)
        val kept = ArrayList<Landing>(minOf(width, sorted.size))
        for (i in sorted.indices) {
            val item = sorted[i]
            val motion = item.runner.motion
            val accept = (item.index >= 0 || item.total <= slowest) &&
                states.add(stateKey(motion)) &&
                blocks.addTo(blockKey(motion), 1) < perBlock &&
                areas.addTo(areaKey(item), 1) < perArea
            if (accept) {
                kept.add(item)
                if (kept.size >= width) break
            }
        }
        return kept
    }

    private fun stateKey(motion: PlayerMotion): Long {
        var h = 0x9E3779B97F4A7C15UL.toLong()
        h = mix(h, Mth.floor(motion.x * 10))
        h = mix(h, Mth.floor(motion.y * 16))
        h = mix(h, Mth.floor(motion.z * 10))
        h = mix(h, Mth.floor(motion.deltaX * 33))
        return mix(h, Mth.floor(motion.deltaZ * 33))
    }

    private fun mix(hash: Long, value: Int): Long {
        val mixed = (hash xor value.toLong()) * 0xBF58476D1CE4E5B9UL.toLong()
        return mixed xor (mixed ushr 27)
    }

    private fun blockKey(motion: PlayerMotion): Long {
        val fy = Mth.floor(motion.y + 1.0E-3)
        val fx = if (motion.hasSupport) motion.supportX else Mth.floor(motion.x)
        val fz = if (motion.hasSupport) motion.supportZ else Mth.floor(motion.z)
        return BlockPos.asLong(fx, fy, fz)
    }

    private fun areaKey(landing: Landing): Long {
        val ax = Mth.floor(landing.position.x / AREA).toLong()
        val az = Mth.floor(landing.position.z / AREA).toLong()
        return (ax shl 32) or (az and 0xFFFFFFFFL)
    }

    /**
     * The hops tried from one landing: some to targets, more like the best so far and like what the known run does.
     */
    private inner class Expansion(val from: Landing) {
        val spot = course.field.spotOf(from.runner.motion)

        /**
         * Where the best hop so far ends.
         */
        var good: Landing? = null
            private set

        private var hopsBuilt = false
        private var cachedHops: Aim.Hops? = null
        private val alike = best?.let { similar(from, it) }
        private val nearGoal = course.goalDistanceSqr(from.runner.motion) <= GOAL_DIVE_RANGE_SQR

        init {
            if (best != null && from.index >= 0 && from.index + 1 < best.landings.size) {
                val next = from.index + 1
                good = fly(from, best.landings[next].hop, next)
            }
        }

        private fun hops(): Aim.Hops? {
            if (!hopsBuilt) {
                hopsBuilt = true
                cachedHops = spot?.let { aim.Hops(from.runner.motion, it, course.field.targets(it)) }
            }
            return cachedHops
        }

        /**
         * Tries hops for [ticks] simulated ones, so more of them where they soon end at a wall.
         */
        fun expand(ticks: Int) {
            val last = simulated + ticks
            while (simulated < last) {
                val good = good
                val pick = random.nextInt(4)
                val hop = when {
                    nearGoal && random.nextInt(6) == 0 -> goalDive(from.runner.motion)
                    good != null && pick < 2 -> varied(good.hop)
                    alike != null && (pick == 2 || spot == null) -> varied(alike)
                    else -> hops()?.next() ?: return
                }
                val landing = fly(from, hop, -1)
                if (landing != null && landing.total < (good?.total ?: Float.MAX_VALUE)) {
                    this.good = landing
                }
            }
        }
    }

    private fun goalDive(motion: PlayerMotion): Hop {
        val tight = random.nextBoolean()
        val launch = course.goalHeading(motion) + random.spread(if (tight) 5f else 14f)
        val run = if (random.nextInt(3) == 0) random.nextInt(1, 3) else 0
        val jumps = random.nextInt(4) != 0
        val curve = if (tight) {
            Curve(random.spread(4f), random.spread(6f))
        } else {
            Curve(random.spread(8f), random.spread(12f))
        }
        return Hop(run, Hop.LONGEST, approach = 0f, launch = launch, curve = curve, side = aim.side(), jumps = jumps)
    }

    /**
     * Where [hop] lands, null where it does harm, ends nowhere or, but for one of the known run, crashes into a wall.
     */
    private fun fly(from: Landing, hop: Hop, index: Int): Landing? {
        scratch.copyFrom(from.runner)
        val motion = scratch.motion
        var hasFlown = false
        simulated += TICKS_TO_START
        var maxTicks = Hop.LONGEST
        var tick = 0
        while (tick < maxTicks) {
            val prevX = motion.deltaX
            val prevZ = motion.deltaZ
            scratch.tick(hop, tick)
            simulated++
            if (isAborted(hop = hop, index = index, hasFlown = hasFlown, tick = tick, prevX = prevX, prevZ = prevZ)) {
                return null
            }
            if (course.isAtGoal(motion)) {
                finish(from, hop, scratch, from.tick + tick + 1)?.let { return it }
            }
            if (shouldLand(motion, hop, hasFlown, tick)) {
                return land(from, hop, scratch, from.tick + tick + 1, index)
            }
            hasFlown = hasFlown || !motion.onGround
            if (tick == Hop.LONGEST - 1 && !motion.onGround && course.isNearCushion(motion)) {
                maxTicks = LONGEST_CUSHION_FLIGHT
            }
            tick++
        }
        return null
    }

    private fun isAborted(
        hop: Hop,
        index: Int,
        hasFlown: Boolean,
        tick: Int,
        prevX: Double,
        prevZ: Double,
    ): Boolean {
        val motion = scratch.motion
        val crashed = index < 0 && !motion.isOnClimbable && isCrash(motion, prevX, prevZ)
        val stalledDrop = !hop.jumps && !hasFlown && motion.deltaY <= 0.0 && tick > hop.run + MAX_DROP_RUN
        return crashed || !course.isSafe(motion) || stalledDrop
    }

    private fun shouldLand(motion: PlayerMotion, hop: Hop, hasFlown: Boolean, tick: Int): Boolean {
        val landed = motion.onGround && (hasFlown || hop.jumps && tick >= hop.run)
        val climbWaypoint = motion.isOnClimbable && !motion.onGround && tick > 0 && tick % CLIMB_WAYPOINT_TICKS == 0
        return landed || climbWaypoint
    }

    private fun isCrash(motion: PlayerMotion, prevX: Double, prevZ: Double): Boolean {
        if (!motion.horizontalCollision) return false
        val speedSqr = prevX * prevX + prevZ * prevZ
        val nowSqr = motion.deltaX * motion.deltaX + motion.deltaZ * motion.deltaZ
        return speedSqr > CRASH_SPEED_SQR && nowSqr < speedSqr * CRASH_KEEP_SQR
    }

    private fun finish(from: Landing, hop: Hop, runner: Runner, tick: Int): Landing? {
        if (tick >= (end?.tick ?: Int.MAX_VALUE) || !course.canStop(runner.motion)) return null
        val landing = Landing(from, hop, runner.copy(), tick, place = 0, left = 0f, index = -1)
        end = landing
        return landing
    }

    private fun land(from: Landing, hop: Hop, runner: Runner, tick: Int, index: Int): Landing? {
        val motion = runner.motion
        val place = if (lane == null) 0 else lane.place(motion, from.place, tick - from.tick) ?: return null
        val left = (if (lane == null) course.field.left(motion) else lane.left(motion, place)) ?: return null
        val landing = Landing(from, hop, runner.copy(), tick, place = place, left = left, index = index)
        landings.computeIfAbsent(tick) { Bucket() }.add(landing)
        return landing
    }

    /**
     * The hop [run] makes closest to [from], turned to end where it does there.
     */
    private fun similar(from: Landing, run: Run): Hop? {
        val list = run.landings
        if (list.size < 2) return null
        var bestIdx = 0
        var bestDiff = Int.MAX_VALUE
        for (i in 0 until list.size - 1) {
            val diff = abs(list[i].tick - from.place)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        val start = list[bestIdx]
        val end = list[bestIdx + 1]
        val turn = end.position.subtract(from.position).yRot - end.position.subtract(start.position).yRot
        return end.hop.copy(launch = end.hop.launch + turn)
    }

    private fun varied(hop: Hop): Hop {
        val width = WIDTHS[random.nextInt(WIDTHS.size)]
        val run = when (random.nextInt(8)) {
            0 -> hop.run + 1
            1 -> maxOf(hop.run - 1, 0)
            else -> hop.run
        }
        val turn = random.spread(width)
        return Hop(
            run = run,
            held = if (hop.held == Hop.LONGEST) hop.held else maxOf(hop.held + random.nextInt(-1, 2), 0),
            approach = if (random.nextInt(4) == 0) hop.approach + random.spread(width * 2) else hop.approach,
            launch = hop.launch + turn,
            curve = varied(hop.curve, width, turn),
            side = if (random.nextInt(8) == 0) aim.side() else hop.side,
            jumps = hop.jumps,
        )
    }

    private fun varied(curve: Curve, width: Float, turn: Float): Curve = Curve(
        from = curve.from + random.spread(width) - turn,
        to = curve.to + random.spread(width * 1.5f) - turn,
        hold = if (random.nextInt(4) == 0) (curve.hold + random.nextInt(-3, 4)).coerceIn(0, 10) else curve.hold,
        ticks = if (random.nextInt(4) == 0) {
            (curve.ticks + random.nextInt(-4, 5)).coerceIn(1, Curve.FLIGHT_TICKS)
        } else {
            curve.ticks
        },
    )

    private companion object {
        const val AREA = 8.0
        const val HORIZON = 48
        const val CRASH_SPEED_SQR = 0.15 * 0.15
        const val CRASH_KEEP_SQR = 0.6 * 0.6

        /**
         * What it costs to try a hop besides its ticks, in ticks.
         */
        const val TICKS_TO_START = 2

        /**
         * How many of the landings of a tick are gone on from around a known run, by how many ticks of hops each.
         */
        val STAGES = listOf(120 to 56, 30 to 168, 12 to 1120)
        val LONG_STAGES = listOf(100 to 48, 28 to 140, 10 to 680)
        const val LONG_RUN_TICKS = 380
        const val MOST_GAIN = 3f
        const val PATIENCE = 60
        const val STUCK_RANGE = 10f
        const val MAX_DROP_RUN = 6
        const val LONGEST_CUSHION_FLIGHT = 56
        const val CLIMB_WAYPOINT_TICKS = 5
        const val GOAL_DIVE_RANGE_SQR = 64.0
        val WIDTHS = floatArrayOf(1f, 4f, 12f, 40f)
    }
}
