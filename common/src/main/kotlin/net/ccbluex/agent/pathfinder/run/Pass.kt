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
import net.ccbluex.agent.simulation.PlayerMotion
import java.util.SplittableRandom
import java.util.TreeMap

/**
 * One sweep over the ticks of a run: from the landings of each tick that look best it tries hops, simulated to where
 * they land. Without a [best] run yet it finds its way by the [Field], else it stays around that run and never gets
 * slower.
 *
 * @agent claude-opus-5-6
 */
internal class Pass(private val crew: Crew, private val best: Run?, private val random: SplittableRandom) {

    private val course = crew.course
    private val lane = best?.let(::Lane)
    private val landings = TreeMap<Int, Landed>()
    private var end: Landing? = null
    private val reached = HashSet<Spot>()
    private var closest = Float.MAX_VALUE
    private var closestTick = 0

    /**
     * The ticks simulated, and what it costs to start hops, in such ticks.
     */
    var simulated = 0L
        private set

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
        landings[0] = Landed().also {
            it += Landing(from = null, hop = hop, runner = course.start, tick = 0, place = 0, left = 0f, index = index)
        }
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
        val quickest = (landings.headMap(tick + HORIZON).values + landed).minOf { it.total }
        val slowest = maxOf(quickest, leastTotal) + slack
        val chosen = if (tick == 0) List(STARTS) { landed.all.first() } else select(landed.all, slowest)
        val expansions = chosen.map { Expansion(it, course.field, best, lane, slack, random.split()) }
        when {
            tick == 0 -> crew.forEach(expansions) { expansion, course -> expansion.expand(course, ticks = 1750) }
            best == null -> crew.forEach(expansions) { expansion, course -> expansion.expand(course, ticks = 448) }
            else -> expandBest(expansions)
        }
        expansions.forEach { it.spot?.let { spot -> reach(spot, tick) } }
        expansions.forEach(::collect)
        return true
    }

    private fun collect(expansion: Expansion) {
        simulated += expansion.simulated
        expansion.landings.forEach { landings.getOrPut(it.tick, ::Landed) += it }
        expansion.end?.takeIf { it.tick < (end?.tick ?: Int.MAX_VALUE) }?.let { end = it }
    }

    /**
     * Tries a few hops from all of them, then more from those whose hops got furthest.
     */
    private fun expandBest(expansions: List<Expansion>) {
        var open = expansions
        for ((count, ticks) in STAGES) {
            open = open.sortedWith(compareBy({ it.from.index < 0 }, { it.good?.total ?: Float.MAX_VALUE })).take(count)
            crew.forEach(open) { expansion, course -> expansion.expand(course, ticks) }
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
        return landed.filter { it.index >= 0 || it.total <= slowest }
            .sortedWith(compareBy({ it.index < 0 }, Landing::left)).asSequence()
            .filter { states.add(state(it.runner.motion)) }
            .filter { blocks.add(it.runner.motion.blockPosition) }
            .filter { areas.add(Mth.floor(it.position.x / AREA) to Mth.floor(it.position.z / AREA)) }
            .take(width).toList()
    }

    private data class State(val x: Int, val y: Int, val z: Int, val deltaX: Int, val deltaZ: Int)

    private fun state(motion: PlayerMotion) = State(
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
     * What landed in a tick, and the fewest ticks the whole run takes by way of it.
     */
    private class Landed {
        val all = ArrayList<Landing>()
        var total = Float.MAX_VALUE
            private set

        operator fun plusAssign(landing: Landing) {
            all += landing
            total = minOf(total, landing.total)
        }
    }

    private companion object {
        const val AREA = 8.0
        const val HORIZON = 48

        /**
         * How many of the landings of a tick are gone on from around a known run, by how many ticks of hops each.
         */
        val STAGES = listOf(120 to 56, 30 to 168, 12 to 1120)
        const val MOST_GAIN = 3f
        const val PATIENCE = 60
        const val STUCK_RANGE = 10f

        /**
         * How many times as many hops are tried from the start as from a landing.
         */
        const val STARTS = 32
    }
}
