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

package net.ccbluex.agent.navigation.walk

import it.unimi.dsi.fastutil.longs.LongSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.captureWalk
import net.ccbluex.agent.natives.createWalkSearch
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Replanner
import net.ccbluex.agent.pathfinder.route.radius
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.RouteSearch
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Keeps the walking path of a navigator searched: asks for a new one when the goal moves, the walk leaves the path
 * or gets stuck, and hands found ones to [follower].
 *
 * From LiquidBounce: [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L481-L575)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Planning(
    private val context: NavigationContext,
    private val follower: Follower,
    private val unbreakable: LongSet,
) {

    private val routes = Replanner<Route>(
        { context.body.level }, VERTICAL_MARGIN, { Terrain(it, canOpenDoors = true) }, context.executor,
    )
    private val stuckSpots = StuckSpots()

    /**
     * Searches in a row that found nothing; each widens the next one.
     */
    private var failures = 0
    private var isWide = false
    private var stuck = false

    /**
     * Whether a stuck spot not avoided yet came up, which restarts a running search.
     */
    private var newStuckSpot = false
    private var wasOffPath = false

    /**
     * When a search last found nothing closer to walk to.
     */
    private var settledAt: Int? = null

    val isSearching: Boolean
        get() = routes.isSearching

    val failed: Boolean
        get() = routes.failed

    val preview: List<Vec3>?
        get() = routes.preview

    /**
     * Whether the last search found nothing closer to walk to.
     */
    val isSettled: Boolean
        get() = settledAt != null

    fun tick(goal: Vec3) {
        routes.tick()
        stuckSpots.tick(goal)
    }

    /**
     * Searches avoid [pos] for a while. A new spot makes the next search due at once; the same spot again waits for
     * the running one, which a restart every few ticks would never let finish.
     */
    fun stuckAt(pos: BlockPos) {
        newStuckSpot = stuckSpots.add(pos) || newStuckSpot
        stuck = true
    }

    /**
     * For a walk without a path.
     */
    fun drop() {
        routes.reset()
        stuck = false
        newStuckSpot = false
    }

    fun reset() {
        routes.reset()
        failures = 0
        isWide = false
        stuck = false
        newStuckSpot = false
        wasOffPath = false
        settledAt = null
    }

    fun forgetStuckSpots() {
        stuckSpots.clear()
    }

    fun blockChanged(pos: BlockPos) {
        routes.blockChanged(pos)
    }

    fun levelChanged() {
        routes.levelChanged()
    }

    fun collect(position: Vec3) {
        if (follower.isJumping && !context.body.player.isStable) {
            return
        }
        when (val result = routes.poll()) {
            Outcome.Searching -> Unit

            Outcome.AlreadyThere -> {
                follower.clear()
                settle()
            }

            is Outcome.Found -> accept(result.value, position)

            is Outcome.Failed -> {
                failures++
                isWide = true
                if (follower.isFinished || follower.stuckAt != null && failures > MAX_WIDENING) {
                    follower.clear()
                }
            }
        }
    }

    /** @agent claude-opus-5-6 */
    private fun settle() {
        if (isWide) settledAt = routes.ticks
        isWide = true
    }

    private fun accept(path: Route, position: Vec3) {
        failures = 0
        stuck = false
        if (path.steps.isEmpty()) {
            follower.clear()
            settle()
            return
        }

        val startIndex = path.joinIndex(position) ?: return routes.forget()

        routes.routeEnds(path.steps.last().to)
        settledAt = null
        follower.follow(path, startIndex)
        context.logger.debug("Following a path of {} steps to {}", path.steps.size, path.end)
        context.listener.routeFound(path)
    }

    fun planIfNeeded(destination: Destination, goal: Vec3, position: Vec3) {
        val path = follower.path
        val offPath = follower.isOffPath()
        val leftPath = offPath && !wasOffPath
        wasOffPath = offPath

        val finishedShort = path != null && follower.isFinished
        val nearStage = path != null && routes.endsAtStage && context.body.player.isStable &&
            position.horizontalDistanceTo(path.end) < Replanner.STAGE_LEAD
        val settled = settledAt.let { it != null && routes.ticks - it < SETTLE_TICKS }

        val needed = (path == null && !settled) || routes.hasGoalMoved(goal) || offPath || finishedShort || stuck ||
            nearStage
        if (!needed || !routes.isDue(urgent = newStuckSpot || leftPath)) return
        if (!context.canSearch()) {
            wasOffPath = offPath && !leftPath
        } else {
            request(destination, goal, position)
            stuck = false
            newStuckSpot = false
        }
    }

    /**
     * @agent claude-fable-5-2
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun request(destination: Destination, goal: Vec3, start: Vec3) {
        settledAt = null
        if (routes.isNewGoal(goal)) {
            failures = 0
            isWide = false
        }
        val widening = 1 shl min(failures, MAX_WIDENING)
        val maxLength = context.options().maxLength * widening
        val abilities = context.captureWalk(stuckSpots.blocks, unbreakable)
        val limits = Limits(
            maxLength,
            maxVisitedNodes = if (abilities.canParkour) MAX_NODES else min(NODES * widening, MAX_NODES),
            visitedNodesPerSlice = NODES_PER_SLICE,
            maxComputeNanos = MAX_COMPUTE_NANOS,
        )

        isWide = isWide || start.distanceTo(goal) > maxLength / 2
        routes.request(
            start, destination, maxLength, stuckSpots.version, stageRange = maxLength * 0.75,
            verticalMargin = if (isWide) WIDE_VERTICAL_MARGIN else VERTICAL_MARGIN,
        ) { terrain, searchGoal ->
            createWalkSearch(terrain, start, searchGoal, abilities, limits)
                ?: RouteSearch(terrain, start, searchGoal, abilities, limits)
        }

        if (follower.path == null && !routes.failed) {
            context.route.searching(start, goal, destination.radius)
        }
    }

    private companion object {
        const val VERTICAL_MARGIN = 16
        const val WIDE_VERTICAL_MARGIN = 32
        const val SETTLE_TICKS = 100
        const val NODES = 8_000
        const val MAX_NODES = 40_000
        const val NODES_PER_SLICE = 5_000
        const val MAX_WIDENING = 2
        val MAX_COMPUTE_NANOS = TimeUnit.SECONDS.toNanos(2)
    }
}
