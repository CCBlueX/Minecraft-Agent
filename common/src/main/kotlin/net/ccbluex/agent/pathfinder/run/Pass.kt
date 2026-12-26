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

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap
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
 */
internal class Pass(private val course: Course, private val best: Run?, private val random: SplittableRandom) {

    private val lane = best?.let(::Lane)
    private val landings = TreeMap<Int, MutableList<Landing>>()
    private var end: Landing? = null
    private val reached = HashSet<Spot>()
    private var closest = Float.MAX_VALUE
    private var closestTick = 0
    private var simulated = 0

    private val aim = Aim(course.field.flights, random)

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
        val index = if (best == null) -1 else 0
        landings[0] = mutableListOf(
            Landing(from = null, hop = hop, runner = course.start, tick = 0, place = 0, left = 0f, index = index),
        )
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
        val (tick, landed) = landings.pollFirstEntry() ?: return false
        if (tick >= (end?.tick ?: Int.MAX_VALUE) || best == null && tick > closestTick + PATIENCE) {
            return false
        }
        val soon = landings.headMap(tick + HORIZON).values + listOf(landed)
        val slowest = maxOf(soon.minOf { it.minOf(Landing::total) }, leastTotal) + slack
        val expansions = select(landed, slowest).map(::Expansion)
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
        for ((count, ticks) in STAGES) {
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
        val states = Counts(1)
        val blocks = Counts(perBlock)
        val areas = Counts(perArea)
        return landed.sortedWith(compareBy({ it.index < 0 }, Landing::left)).asSequence()
            .filter { it.index >= 0 || it.total <= slowest }
            .filter { states.add(state(it.runner.motion)) }
            .filter { blocks.add(it.runner.motion.blockPosition) }
            .filter { areas.add(Mth.floor(it.position.x / AREA) to Mth.floor(it.position.z / AREA)) }
            .take(width).toList()
    }

    private fun state(motion: PlayerMotion) = listOf(
        Mth.floor(motion.x * 10), Mth.floor(motion.y * 16), Mth.floor(motion.z * 10),
        Mth.floor(motion.deltaX * 33), Mth.floor(motion.deltaZ * 33),
    )

    /**
     * Counts what is alike, up to [max] of it.
     */
    private class Counts(private val max: Int) {
        private val counts = Object2IntOpenHashMap<Any>()

        fun add(key: Any): Boolean = counts.addTo(key, 1) < max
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

        private val hops = spot?.let { aim.Hops(from.runner.motion, it, course.field.targets(it)) }
        private val alike = best?.let { similar(from, it) }

        init {
            if (best != null && from.index >= 0) {
                val next = from.index + 1
                good = fly(from, best.landings[next].hop, next)
            }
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
                    good != null && pick < 2 -> varied(good.hop)
                    alike != null && (pick == 2 || hops == null) -> varied(alike)
                    else -> hops?.next() ?: return
                }
                val landing = fly(from, hop, -1)
                if (landing != null && landing.total < (good?.total ?: Float.MAX_VALUE)) {
                    this.good = landing
                }
            }
        }
    }

    /**
     * Where [hop] lands, null where it does harm, ends nowhere or, but for one of the known run, crashes into a wall.
     */
    private fun fly(from: Landing, hop: Hop, index: Int): Landing? {
        val runner = from.runner.copy()
        val motion = runner.motion
        var hasFlown = false
        simulated += TICKS_TO_START
        for (tick in 0 until Hop.LONGEST) {
            val speed = motion.horizontalSpeed
            runner.tick(hop, tick)
            simulated++
            val hasCrashed = motion.horizontalCollision && speed > 0.15 && motion.horizontalSpeed < speed * 0.6
            if (hasCrashed && index < 0 || !course.isSafe(motion)) {
                return null
            }
            if (course.isAtGoal(motion)) {
                return finish(from, hop, runner, from.tick + tick + 1)
            }
            if (motion.onGround && (hasFlown || tick >= hop.run)) {
                return land(from, hop, runner, from.tick + tick + 1, index)
            }
            hasFlown = hasFlown || !motion.onGround
        }
        return null
    }

    private fun finish(from: Landing, hop: Hop, runner: Runner, tick: Int): Landing? {
        if (!course.canStop(runner.motion)) {
            return null
        }
        val landing = Landing(from, hop, runner, tick, place = 0, left = 0f, index = -1)
        if (tick < (end?.tick ?: Int.MAX_VALUE)) {
            end = landing
        }
        return landing
    }

    private fun land(from: Landing, hop: Hop, runner: Runner, tick: Int, index: Int): Landing? {
        val motion = runner.motion
        val place = if (lane == null) 0 else lane.place(motion, from.place, tick - from.tick) ?: return null
        val left = (if (lane == null) course.field.left(motion) else lane.left(motion, place)) ?: return null
        val landing = Landing(from, hop, runner, tick, place = place, left = left, index = index)
        landings.getOrPut(tick, ::mutableListOf) += landing
        return landing
    }

    /**
     * The hop [run] makes closest to [from], turned to end where it does there.
     */
    private fun similar(from: Landing, run: Run): Hop {
        val (start, end) = run.landings.zipWithNext().minBy { (start) -> abs(start.tick - from.place) }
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

        /**
         * What it costs to try a hop besides its ticks, in ticks.
         */
        const val TICKS_TO_START = 2

        /**
         * How many of the landings of a tick are gone on from around a known run, by how many ticks of hops each.
         */
        val STAGES = listOf(120 to 56, 30 to 168, 12 to 1120)
        const val MOST_GAIN = 3f
        const val PATIENCE = 60
        const val STUCK_RANGE = 10f
        val WIDTHS = floatArrayOf(1f, 4f, 12f, 40f)
    }
}
