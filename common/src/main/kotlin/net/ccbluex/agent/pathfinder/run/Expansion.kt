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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.simulation.PlayerMotion
import java.util.SplittableRandom
import kotlin.math.abs

/**
 * The hops tried [from] one landing: some to targets of the [field], more like the best so far and like what the known
 * run [best] does, the way of which is [lane]. Landings more than [slack] worse than the best are let go.
 *
 * @agent claude-opus-5-6
 */
internal class Expansion(
    val from: Landing,
    private val field: Field,
    private val best: Run?,
    private val lane: Lane?,
    private val slack: Float,
    private val random: SplittableRandom,
) {

    private val aim = Aim(field.flights, field.maxDrop, field.maxRise, random)
    private val hops by lazy(LazyThreadSafetyMode.NONE) {
        spot?.let { aim.Hops(from.runner.motion, it, field.targets(it)) }
    }
    private val alike = best?.let(::similar)

    val spot = field.spotOf(from.runner.motion)
    val landings = ArrayList<Landing>()

    /**
     * Where the best hop so far ends.
     */
    var good: Landing? = null
        private set

    /**
     * The first of the hops to the goal, null without one.
     */
    var end: Landing? = null
        private set

    /**
     * The ticks simulated, and what it costs to start hops, in such ticks.
     */
    var simulated = 0L
        private set

    /**
     * Tries hops over [course] for [ticks] simulated ones, so more of them where they soon end at a wall.
     */
    fun expand(course: Course, ticks: Int) {
        if (simulated == 0L && best != null && from.index >= 0) {
            val next = from.index + 1
            good = fly(course, best.hops[next], next)
        }
        val last = simulated + ticks
        while (simulated < last) {
            val good = good
            val pick = random.nextInt(4)
            val hop = when {
                isNearGoal(course) && random.nextInt(6) == 0 -> intoGoal(course)
                good != null && pick < 2 -> varied(good.hop)
                alike != null && (pick == 2 || hops == null) -> varied(alike)
                else -> hops?.next() ?: return
            }
            val landing = fly(course, hop, -1)
            if (landing != null && landing.total < (good?.total ?: Float.MAX_VALUE)) {
                this.good = landing
            }
        }
    }

    private fun isNearGoal(course: Course): Boolean =
        course.finish.wayFrom(from.runner.motion).lengthSqr() < Mth.square(NEAR_GOAL)

    /**
     * A hop the shortest way to where the run ends.
     */
    private fun intoGoal(course: Course): Hop = Hop(
        run = if (random.nextInt(3) == 0) random.nextInt(1, 3) else 0,
        held = Hop.LONGEST,
        approach = 0f,
        launch = course.finish.wayFrom(from.runner.motion).yRot + random.spread(10f),
        curve = Curve(random.spread(6f), random.spread(9f)),
        side = aim.side(),
        jumps = random.nextInt(4) != 0,
    )

    /**
     * Where [hop] lands, null where it does harm, ends nowhere or, but for one of the known run, crashes into a wall.
     * In water and on a ladder it is over every few ticks.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun fly(course: Course, hop: Hop, index: Int): Landing? {
        val runner = from.runner.copy(course.start)
        val motion = runner.motion
        var hasFlown = false
        simulated += TICKS_TO_START
        var tick = 0
        while (tick < Hop.LONGEST || tick < LONGEST_FALL && course.isNearCushion(motion)) {
            val speed = motion.horizontalSpeed
            runner.tick(hop, tick)
            simulated++
            tick++
            if (index < 0 && isLost(hop, motion, tick, hasFlown, speed) || !course.isSafe(motion)) return null
            finish(course, hop, runner, from.tick + tick)?.let { return it }
            if (isOver(hop, motion, tick, hasFlown)) return land(hop, runner, from.tick + tick, index)
            hasFlown = hasFlown || !motion.onGround
        }
        return null
    }

    private fun isOver(hop: Hop, motion: PlayerMotion, tick: Int, hasFlown: Boolean): Boolean =
        if (motion.isHeld && !motion.onGround) {
            tick % HELD_TICKS == 0
        } else {
            motion.onGround && (hasFlown || hop.jumps && tick > hop.run)
        }

    private fun isLost(hop: Hop, motion: PlayerMotion, tick: Int, hasFlown: Boolean, speed: Double): Boolean =
        !motion.isHeld && hasCrashed(motion, speed) || !hasFlown && tick > hop.run + LONGEST_STEP

    private val PlayerMotion.isHeld: Boolean
        get() = isOnClimbable || isInWater

    private fun hasCrashed(motion: PlayerMotion, speed: Double): Boolean =
        motion.horizontalCollision && speed > 0.15 && motion.horizontalSpeed < speed * 0.6

    private fun finish(course: Course, hop: Hop, runner: Runner, tick: Int): Landing? {
        if (!course.finish.isReached(runner.motion) || !course.canStop(runner.motion)) {
            return null
        }
        val landing = Landing(from, hop, runner, tick, place = 0, left = 0f, index = -1)
        if (tick < (end?.tick ?: Int.MAX_VALUE)) {
            end = landing
        }
        return landing
    }

    private fun land(hop: Hop, runner: Runner, tick: Int, index: Int): Landing? {
        val motion = runner.motion
        val place = if (lane == null) 0 else lane.place(motion, from.place, tick - from.tick) ?: return null
        val left = (if (lane == null) field.left(motion) else lane.left(motion, place)) ?: return null
        val landing = Landing(from, hop, runner, tick, place, left, index)
        if (index >= 0 || landing.total <= (good?.total ?: Float.MAX_VALUE) + slack) {
            landings += landing
        }
        return landing
    }

    /**
     * The hop [run] makes closest to [from], turned to end where it does there.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun similar(run: Run): Hop {
        val index = (0 until run.hops.lastIndex).minBy { abs(run.landingTicks[it] - from.place) }
        val end = run.points[index + 1]
        val turn = end.subtract(from.position).yRot - end.subtract(run.points[index]).yRot
        return run.hops[index + 1].copy(launch = run.hops[index + 1].launch + turn)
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
        /**
         * What it costs to try a hop besides its ticks, in ticks.
         */
        const val TICKS_TO_START = 2
        const val NEAR_GOAL = 8.0
        const val LONGEST_FALL = 56

        /**
         * The ticks after which a hop off an edge that has not left the ground is given up.
         */
        const val LONGEST_STEP = 7
        const val HELD_TICKS = 5
        val WIDTHS = floatArrayOf(1f, 4f, 12f, 40f)
    }
}
