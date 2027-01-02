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
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.safeFall
import net.ccbluex.agent.pathfinder.route.BackgroundSearch
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.run.Course
import net.ccbluex.agent.pathfinder.run.RouteSearch
import net.ccbluex.agent.pathfinder.run.Run
import net.ccbluex.agent.simulation.MotionTraits
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit

/**
 * Works out a run from where the player stands to within [radius] of [goal], without moving it. The owner calls
 * [tick] once a tick on the game thread until the search [isDone].
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
public class RunSearch internal constructor(
    context: NavigationContext,
    public val goal: Vec3,
    public val radius: Double,
    speedrun: Speedrun,
    private var onDone: ((RunSearch) -> Unit)? = null,
) {

    private var search: BackgroundSearch<Run>? = BackgroundSearch({ context.body.level }, executor = POOL)
    private var route: RouteSearch? = null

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
        get() = if (isDone) 1f else route?.progress ?: 0f

    init {
        val body = context.body
        val start = body.player.position()
        val yRot = body.movementYRot
        val traits = MotionTraits.capture(body.player)
        val maxFall = context.safeFall()
        val viewStep = body.viewStep
        val maxTurn = speedrun.turnSpeed ?: if (body.traits.navigatesInMovementTick) CLIENT_TURN else BOT_TURN
        val destination = NearDestination(goal, radius)
        val region = destination.region(start, context.options().maxLength, VERTICAL_MARGIN)
        val started = System.nanoTime()
        val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(speedrun.thinkTicks * MILLIS_PER_TICK)
        search?.request(goal, region) { terrain ->
            val course = Course(
                terrain, start, yRot, destination, traits, maxFall, viewStep, maxTurn, speedrun.riskyJumps,
            )
            RouteSearch(course, speedrun.threads, speedrun.budget, speedrun.seed, started, timeoutNanos).also {
                route = it
            }
        }
    }

    /**
     * Goes on for one tick; true once it is done.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    public fun tick(): Boolean {
        if (!isDone) {
            val outcome = search?.poll() ?: Outcome.Searching
            run = route?.best
            if (outcome != Outcome.Searching) {
                finish()
            }
        }
        return isDone
    }

    /**
     * Ends the search with the best [run] so far.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    public fun cancel() {
        if (!isDone) {
            run = route?.best
            finish()
        }
    }

    /**
     * @agent gemini-4-neon
     */
    private fun finish() {
        search?.cancel()
        search = null
        route = null
        isDone = true
        onDone?.invoke(this)
        onDone = null
    }

    internal fun blockChanged(pos: BlockPos) {
        search?.blockChanged(pos)
    }

    private companion object {
        /**
         * Runs of all players are worked out here, so that they leave the searches of walks their threads.
         */
        val POOL = ForkJoinPool((Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1))
        const val MILLIS_PER_TICK = 50L
        const val VERTICAL_MARGIN = 16

        /**
         * How far the view turns in a tick: on a client as far as quick players turn it, a bot on a server turns
         * slower.
         */
        const val CLIENT_TURN = 90f
        const val BOT_TURN = 40f
    }
}
