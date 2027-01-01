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
package net.ccbluex.agent.navigation.run

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.natives.NativeCourse
import net.ccbluex.agent.natives.NativeEffort
import net.ccbluex.agent.natives.NativeFinish
import net.ccbluex.agent.natives.NativeMoves
import net.ccbluex.agent.natives.NativePlayer
import net.ccbluex.agent.natives.NativeRunSearch
import net.ccbluex.agent.natives.NativeTurning
import net.ccbluex.agent.natives.nativeRun
import net.ccbluex.agent.natives.toNative
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.safeFall
import net.ccbluex.agent.pathfinder.route.BackgroundSearch
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.run.Course
import net.ccbluex.agent.pathfinder.run.RouteSearch
import net.ccbluex.agent.pathfinder.run.Run
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Mechanics
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Works out a run from where the player stands to [destination], without moving it. The owner calls [tick]
 * once a tick on the game thread until the search [isDone].
 *
 * @agent claude-opus-5-6
 */
public class RunSearch internal constructor(
    context: NavigationContext,
    public val destination: Destination,
    speedrun: Speedrun,
) {

    private val body = context.body
    private val search = BackgroundSearch<Run>({ body.level }, executor = POOL)
    private val budget = speedrun.budget
    private var ticksLeft = speedrun.thinkTicks

    @Volatile
    private var native: NativeRunSearch<Run>? = null

    @Volatile
    private var kotlin: RouteSearch? = null

    public var isDone: Boolean = false
        private set

    /**
     * The quickest run found so far, null without one.
     */
    public var run: Run? = null
        private set

    /**
     * How much of [Speedrun.budget] is used up, from 0 to 1. A search may be done before.
     */
    public val progress: Float
        get() = when {
            isDone -> 1f
            else -> kotlin?.progress ?: native?.let { (it.ticks.toFloat() / budget).coerceAtMost(1f) } ?: 0f
        }

    init {
        val start = body.player.position()
        val yRot = body.movementYRot
        val traits = MotionTraits.capture(body.player)
        val maxFall = context.safeFall()
        val viewStep = body.viewStep
        val maxTurn = speedrun.turnSpeed ?: if (body.traits.navigatesInMovementTick) CLIENT_TURN else BOT_TURN
        val region = destination.region(start, context.options().maxLength, VERTICAL_MARGIN)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(speedrun.thinkTicks * MILLIS_PER_TICK)
        val threads = speedrun.threads.coerceAtMost(POOL.parallelism)
        val goal = (destination as? NearDestination)?.takeIf { speedrun.riskyJumps && maxFall >= HARMLESS_FALL }
        search.request(destination.ends.first(), region) { terrain ->
            val newKotlinSearch = {
                val course = Course(
                    terrain, start, yRot, destination, traits, maxFall, viewStep, maxTurn, speedrun.riskyJumps,
                )
                RouteSearch(course, speedrun.threads, speedrun.budget, speedrun.seed, deadline).also { kotlin = it }
            }
            val found = goal?.let {
                val course = course(start, yRot, it, maxFall, NativeTurning(maxTurn, first = 180f, viewStep), traits)
                nativeRun(
                    terrain.level, traits.toNative(canSprint = true), course,
                    NativeEffort(speedrun.budget, threads, speedrun.seed, patience = 2),
                    newKotlinSearch = newKotlinSearch,
                ) { run -> Run.from(start, run) }
            }
            native = found
            found?.let { Shared(it, threads) } ?: newKotlinSearch()
        }
    }

    /**
     * Goes on for one tick; true once it is done.
     */
    public fun tick(): Boolean {
        if (!isDone) {
            val outcome = search.poll()
            run = kotlin?.best ?: native?.best
            if (outcome != Outcome.Searching || --ticksLeft < 0) cancel()
        }
        return isDone
    }

    /**
     * A player at rest at [start], who has to come to rest at [goal] as well. 1.8 players neither swim nor climb.
     */
    private fun course(
        start: Vec3,
        yRot: Float,
        goal: NearDestination,
        maxFall: Int,
        turning: NativeTurning,
        traits: MotionTraits,
    ): NativeCourse {
        val player = NativePlayer().apply {
            pos = start
            deltaMovement = PlayerMotion.RESTING
            onGround = true
        }
        val isModern = traits.mechanics != Mechanics.V1_8
        val moves = NativeMoves(canSwim = isModern, canClimb = isModern, maxDamage = maxFall - HARMLESS_FALL)
        return NativeCourse(player, NativeFinish.Near(goal.center, goal.radius), yRot, mustStop = true, turning, moves)
    }

    /**
     * Ends the search with the best [run] so far.
     */
    public fun cancel() {
        search.cancel()
        isDone = true
    }

    internal fun blockChanged(pos: BlockPos) {
        search.blockChanged(pos)
    }

    /**
     * A [search] on [threads] of the library's own, which goes on while as many of this pool are free.
     */
    private class Shared(private val search: Search<Run>, private val threads: Int) : Search<Run> by search {
        override fun advance(): Outcome<Run> {
            THREADS.acquireUninterruptibly(threads)
            try {
                return search.advance()
            } finally {
                THREADS.release(threads)
            }
        }
    }

    private companion object {
        /**
         * Runs of all players are worked out here, so that they leave the searches of walks their threads.
         */
        val POOL = ForkJoinPool((Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1))
        val THREADS = Semaphore(POOL.parallelism, true)
        const val MILLIS_PER_TICK = 50L
        const val VERTICAL_MARGIN = 16
        const val HARMLESS_FALL = 3

        /**
         * How far the view turns in a tick: on a client as far as quick players turn it, a bot on a server turns
         * slower.
         */
        const val CLIENT_TURN = 90f
        const val BOT_TURN = 40f
    }
}
