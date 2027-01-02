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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.natives.NativeException
import net.ccbluex.agent.natives.SharedLevel
import net.ccbluex.agent.natives.isStraightWalkBlocked
import net.ccbluex.agent.navigation.ride.Boating
import net.ccbluex.agent.navigation.walk.BlockActions
import net.ccbluex.agent.navigation.walk.Follower
import net.ccbluex.agent.navigation.walk.Hops
import net.ccbluex.agent.navigation.walk.Planning
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.radius
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.isStraightWalkable

/**
 * The way one tick of a [Navigator] goes towards its goal: arrived and standing, riding, flying or gliding, straight
 * on, along the searched path, or without one yet.
 *
 * From LiquidBounce: [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L253-L328), [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L389-L443)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Course(
    private val context: NavigationContext,
    private val lookAhead: LookAhead,
    private val actions: BlockActions,
    private val follower: Follower,
    private val heading: Heading,
    private val planning: Planning,
) {

    private val body = context.body
    private val route = context.route
    private val player get() = body.player
    val travel = Travel(context, ::stopWalking, ::resetWalk)
    private val hops = Hops(context, follower.stride)
    private val boating = Boating(context)

    /**
     * Whether the goal is reached by walking straight on, as of the last tick on the ground.
     */
    private var straight = false
    private var straightGoal: Vec3? = null

    /**
     * When the way straight to the goal was last looked at, and when the game last had nothing in it.
     */
    private var checkedAt = 0
    private var clearAt = 0
    private var failed = false

    /**
     * Whether the last tick ended at the destination.
     */
    var arrived = false
        private set

    /**
     * The goal of the last tick navigated, null once halted.
     */
    var lastGoal: Vec3? = null
        private set

    /**
     * @agent claude-opus-5-6
     */
    val isRunning: Boolean
        get() = travel.isRunning

    val isBridging: Boolean
        get() = follower.path != null && follower.building

    /**
     * Whether the player leans over an edge, where letting go of the keys lets it fall.
     *
     * @agent claude-opus-5-6
     */
    val isOverEdge: Boolean
        get() {
            val floor = BlockPos.containing(player.x, player.y - 1.0E-3, player.z)
            return player.onGround() && body.level.getBlockState(floor).getCollisionShape(body.level, floor).isEmpty
        }

    val isStranded: Boolean
        get() = !straight && follower.path == null && (planning.failed || planning.isSettled)

    /**
     * @agent gemini-4-neon
     */
    val isHoldingShore: Boolean
        get() = boating.isHoldingShore

    /**
     * One tick towards [destination]; true for a plain walk.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun move(keys: MovementKeys, destination: Destination): Boolean {
        val position = player.position()
        val goal = destination.ends.minBy(position::distanceToSqr)
        planning.tick(goal)
        lastGoal = goal

        if (destination.isReached(player.rootVehicle.position()) && !(isBridging && isOverEdge)) {
            markArrived(keys, goal)
            return false
        }
        arrived = false

        val options = context.options()
        val isKnown = if (straight) straightGoal == goal else follower.path != null
        if (player.onGround() && !(isKnown && player.tickCount - checkedAt in 0 until CHECK_TICKS)) {
            checkedAt = player.tickCount
            straight = position.distanceToSqr(goal) <= Mth.square(options.maxLength) &&
                isStraight(position, goal, destination.radius)
        }

        if (moveTransport(keys, destination, goal)) {
            return false
        }

        if (straight) {
            walkStraight(keys, goal)
            lookAhead.aim(goal)
            return true
        }

        return followPlannedPath(keys, destination, goal, position)
    }

    /**
     * The library finds out quickly what is in the way; that nothing is, is asked of the game, but not every tick.
     *
     * @agent claude-opus-5-6
     */
    private fun isStraight(from: Vec3, goal: Vec3, stopDistance: Double): Boolean {
        val safeFall = context.safeFall()
        val isBlocked = try {
            val blocks = (body.level as? SharedLevel)?.liveBlocks
            val terrain = blocks?.terrainAt(player.blockPosition(), canSprint = true)
            terrain?.isStraightWalkBlocked(from, goal, stopDistance, safeFall)
        } catch (e: NativeException) {
            context.logger.warn("The native library did not check the way", e)
            null
        }
        if (isBlocked == true) return false
        val wasClear = straightGoal?.closerThan(goal, 1.0) == true && player.tickCount - clearAt in 0 until CLEAR_TICKS
        if (isBlocked == false && wasClear) return true
        val isLong = isBlocked == false && !from.closerThan(goal, 8.0)
        val near = if (isLong) from.add(goal.subtract(from).normalize().scale(8.0)) else goal
        val distance = if (isLong) 3.0 else stopDistance
        val isClear = isStraightWalkable(Terrain.live(body.level), from, near, distance, safeFall)
        if (isClear) clearAt = player.tickCount
        return isClear
    }

    /**
     * @agent claude-opus-5-6
     */
    private fun markArrived(keys: MovementKeys, goal: Vec3) {
        stop(keys)
        heading.forgetLook()
        route.done()
        if (!arrived) {
            arrived = true
            travel.haltRun()
            context.listener.arrived(goal)
        }
    }

    private fun moveTransport(keys: MovementKeys, destination: Destination, goal: Vec3): Boolean = when {
        boating.tick(follower) -> {
            boating.walkTarget?.let { heading.walkTowards(keys, it, sprint = false) } ?: stop(keys)
            true
        }
        travel.ride(goal, destination.radius) -> true
        flies(destination, goal) -> {
            lookAhead.aim(heading.target)
            true
        }
        else -> false
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun followPlannedPath(keys: MovementKeys, destination: Destination, goal: Vec3, position: Vec3): Boolean {
        straightGoal = null
        planning.collect(position)

        val path = follower.path
        val plainWalk = if (path != null && !follower.isFinished) {
            followPath(keys).also {
                if (follower.view != null) {
                    lookAhead.reset()
                } else {
                    val ahead = follower.pointAhead(player.position(), lookAhead.distance.toDouble())
                    lookAhead.aim(follower.bridgeTarget ?: ahead)
                }
            }
        } else {
            fallback(keys, destination, goal).also { lookAhead.aim(heading.target) }
        }

        planning.planIfNeeded(destination, goal, position)
        reportFailure(goal)
        return plainWalk
    }

    /**
     * A tick without a goal.
     */
    fun halt() {
        lastGoal = null
        arrived = false
        failed = false
        travel.halt()
        boating.halt()
        stopWalking()
    }

    fun blockChanged(pos: BlockPos) {
        travel.blockChanged(pos)
    }

    /**
     * @agent gemini-4-neon
     */
    fun levelChanged() {
        travel.levelChanged()
        boating.levelChanged()
    }

    private fun reportFailure(goal: Vec3) {
        if (planning.failed && !failed) {
            context.logger.debug("No way found to {}", goal)
            context.listener.failed(goal)
        }
        failed = planning.failed
    }

    private fun flies(destination: Destination, goal: Vec3): Boolean {
        if (!travel.fly(destination, goal, straight)) {
            return false
        }
        heading.target = travel.target
        heading.sprint = travel.sprint
        return true
    }

    /**
     * @agent claude-opus-5-5
     */
    private fun walkStraight(keys: MovementKeys, goal: Vec3) {
        planning.drop()
        follower.clear()
        actions.idle()

        straightGoal = goal
        heading.walkTowards(keys, goal, sprint = true)
        keys.jump = keys.jump || hops.starts(player.position(), goal)

        route.blocks(emptyList(), emptyList())
        route.following(listOf(player.position(), goal), straightProgress)
    }

    private fun followPath(keys: MovementKeys): Boolean {
        val path = follower.path ?: return false
        val state = follower.tick(keys, body.inputYRot)
        if (state == FollowState.STUCK) {
            follower.stuckAt?.let {
                planning.stuckAt(it)
                context.logger.debug("Stuck before {}", it)
                context.listener.stuck(it)
            }
        }

        heading.target = follower.target
        heading.sprint = follower.sprint && (!keys.sneak || follower.dive)

        route.blocks(follower.remainingBreaks, follower.remainingPlaces)
        route.following(path.points, follower)
        return state == FollowState.WALKING && follower.isPlainWalk && !actions.isActive
    }

    /**
     * Without a path: the rest of the way within the feet block, else on over plain ground while the first path is
     * searched, else standing still.
     */
    private fun fallback(keys: MovementKeys, destination: Destination, goal: Vec3): Boolean {
        actions.idle()

        val searching = planning.isSearching
        val target = context.finalApproach(destination, goal)
            ?: goal.takeIf { searching && !planning.failed && context.hasHeadway(it) }
        if (target != null) {
            heading.walkTowards(keys, target, sprint = target === goal)
        } else {
            stop(keys)
        }

        when {
            planning.failed -> route.invalid()
            searching -> route.searching(player.position(), goal, destination.radius, planning.preview)
            else -> route.done()
        }
        return false
    }

    private fun stop(keys: MovementKeys) {
        actions.idle()
        heading.stop(keys)
    }

    private fun stopWalking() {
        resetWalk()
        route.clear()
    }

    private fun resetWalk() {
        planning.reset()
        follower.clear()
        actions.idle()
        straight = false
        straightGoal = null
        heading.clear()
    }

    private val straightProgress = TargetProgress(body, { straightGoal != null }) { straightGoal }

    private companion object {
        /**
         * Ticks between two looks at the way straight to a goal that does not move.
         */
        const val CHECK_TICKS = 5

        /**
         * Ticks a way without anything in it counts as such, while the library sees nothing in it either.
         */
        const val CLEAR_TICKS = 10
    }
}
