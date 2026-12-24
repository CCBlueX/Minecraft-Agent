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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.simulation.PlayerMotion
import java.util.SplittableRandom
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.asin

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

    private val width = if (best == null) 40 else 20
    private val perArea = if (best == null) 12 else 20
    private val perBlock = if (best == null) 4 else 7
    private val slack = if (best == null) 10f else 6f
    private val tries = if (best == null) 32 else 48

    init {
        val yRot = course.start.yRot
        val hop = Hop(0, 0, launch = yRot, from = yRot, to = yRot)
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
        if (tick >= (end?.tick ?: Int.MAX_VALUE) || tick > closestTick + PATIENCE) {
            return false
        }
        val soon = landings.headMap(tick + HORIZON).values + listOf(landed)
        val slowest = soon.minOf { it.minOf(Landing::total) } + slack
        for (landing in select(landed, slowest)) {
            course.field.spotOf(landing.runner.motion)?.let { reach(it, tick) }
            expand(landing, if (tick == 0) FIRST_TRIES else tries)
        }
        return true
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

    private fun expand(from: Landing, tries: Int) {
        val targets = course.field.targets(from.runner.motion)
        val known = best?.landings?.takeIf { from.index >= 0 }?.get(from.index + 1)
        val alike = best?.let { similar(from, it) }
        var good = known?.let { fly(from, it.hop, from.index + 1) }
        repeat(tries) {
            val pick = random.nextInt(4)
            val hop = when {
                good != null && pick < 2 -> varied(good.hop)
                alike != null && (pick == 2 || targets.isEmpty()) -> varied(alike)
                targets.isEmpty() -> return
                else -> aimed(from.runner.motion, targets[random.nextInt(targets.size)])
            }
            val landing = fly(from, hop, -1)
            if (landing != null && landing.total < (good?.total ?: Float.MAX_VALUE)) {
                good = landing
            }
        }
    }

    private fun fly(from: Landing, hop: Hop, index: Int): Landing? {
        val runner = from.runner.copy()
        val motion = runner.motion
        var hasFlown = false
        for (tick in 0 until LONGEST_HOP) {
            runner.tick(hop, tick)
            if (!course.isSafe(motion)) {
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
     * A hop to a random point of [target], aimed so that the speed sideways to it is used up on the way.
     */
    private fun aimed(motion: PlayerMotion, target: Spot): Hop {
        val x = target.centerX + random.nextDouble(-0.7, 0.7) - motion.x
        val z = target.centerZ + random.nextDouble(-0.7, 0.7) - motion.z
        val sideways = (motion.deltaX * z - motion.deltaZ * x) / maxOf(Mth.length(x, z), 0.01)
        val lead = asin((sideways * 1.7).coerceIn(-1.0, 1.0)).toFloat() * Mth.RAD_TO_DEG
        val curve = spread(30f)
        val launch = Vec3(x, 0.0, z).yRot + lead - curve + spread(12f)
        val flight = launch + spread(12f)
        val run = when {
            motion.horizontalSpeed < SLOW -> random.nextInt(LONGEST_RUN)
            random.nextInt(5) < 3 -> 0
            else -> random.nextInt(1, 1 + random.nextInt(1, LONGEST_RUN))
        }
        val held = if (random.nextInt(4) == 0) random.nextInt(Hop.FLIGHT_TICKS) else LONGEST_HOP
        return Hop(run, held, launch, flight, flight + curve * 2 + spread(12f))
    }

    /**
     * The hop [run] makes closest to [from], turned to end where it does there.
     */
    private fun similar(from: Landing, run: Run): Hop {
        val (start, end) = run.landings.zipWithNext().minBy { (start) -> abs(start.tick - from.place) }
        val turn = end.position.subtract(from.position).yRot - end.position.subtract(start.position).yRot
        return end.hop.changed(end.hop.run, end.hop.held, turn, turn, turn)
    }

    private fun varied(hop: Hop): Hop {
        val width = WIDTHS[random.nextInt(WIDTHS.size)]
        val run = when (random.nextInt(8)) {
            0 -> hop.run + 1
            1 -> maxOf(hop.run - 1, 0)
            else -> hop.run
        }
        val held = if (hop.held == LONGEST_HOP) hop.held else maxOf(hop.held + random.nextInt(-1, 2), 0)
        return hop.changed(run, held, spread(width), spread(width), spread(width * 1.5f))
    }

    /**
     * Up to [width] either way, mostly little.
     */
    private fun spread(width: Float): Float =
        ((random.nextDouble() + random.nextDouble() + random.nextDouble()) / 1.5 - 1.0).toFloat() * width

    private companion object {
        const val AREA = 8.0
        const val HORIZON = 48
        const val FIRST_TRIES = 4000
        const val SLOW = 0.1
        const val LONGEST_RUN = 12
        const val LONGEST_HOP = 40
        const val PATIENCE = 60
        const val STUCK_RANGE = 10f
        val WIDTHS = floatArrayOf(2f, 6f, 16f)
    }
}
