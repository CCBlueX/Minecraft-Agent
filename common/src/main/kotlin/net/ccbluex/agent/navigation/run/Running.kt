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
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.getDirectionalInputForYRot
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.MIN_SPRINT_FOOD
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Progress
import net.ccbluex.agent.navigation.motionState
import net.ccbluex.agent.navigation.withKeys
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.radius
import net.ccbluex.agent.pathfinder.run.Run
import kotlin.math.abs

/**
 * Runs to goals for a walking navigator with a [net.ccbluex.agent.navigation.Options.speedrun]: the player stands
 * while a [RunSearch] works out the way, then plays the [Run] tick for tick. The walk goes on to a goal no run is found
 * to, one that moves, and where the player leaves the run or is moved before it.
 *
 * @agent claude-opus-5-6
 */
internal class Running(private val context: NavigationContext) : Progress {

    private val body = context.body
    private val player get() = body.player
    private val searches = ArrayList<RunSearch>()

    private var goal: Vec3? = null
    private var phase: Phase = Phase.Walking

    /**
     * Whether the player runs to the goal or stands for it.
     */
    val isActive: Boolean
        get() = phase != Phase.Walking

    override val isMoving: Boolean
        get() = phase is Phase.Playing

    override val ahead: List<Vec3>
        get() {
            val playing = phase as? Phase.Playing ?: return emptyList()
            return playing.run.points.filterIndexed { index, _ -> playing.run.landingTicks[index] > playing.next }
        }

    private val canSprint: Boolean
        get() = player.foodData.foodLevel > MIN_SPRINT_FOOD

    /**
     * Ticks before a key the view has to be asked for: a server turns a bot before it moves it.
     */
    private val lead: Int
        get() = if (body.traits.navigatesInMovementTick) 0 else 1

    /**
     * The search the player stands for.
     */
    val search: RunSearch?
        get() = (phase as? Phase.Planning)?.search

    override fun head(partialTicks: Float): Vec3 = player.getPosition(partialTicks)

    /**
     * One tick towards [destination], the [goal] of it; false to walk. A goal [straight] ahead is walked to.
     */
    fun navigate(destination: Destination, goal: Vec3, straight: Boolean): Boolean {
        if (phase !is Phase.Playing || canStop()) {
            choose(goal, straight)
        }
        when (val phase = phase) {
            Phase.Walking -> Unit
            is Phase.Stopping -> stop(phase, destination, goal)
            is Phase.Planning -> plan(phase, destination, goal)
            is Phase.Playing -> play(phase)
        }
        return isActive
    }

    /**
     * Forgets the goal, so the next one is run to again.
     */
    fun halt() {
        enter(Phase.Walking, goal = null)
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun search(destination: Destination, speedrun: Speedrun): RunSearch =
        RunSearch(context, destination, speedrun, searches::remove).also { searches += it }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun levelChanged() {
        halt()
        searches.toList().forEach(RunSearch::cancel)
        searches.clear()
    }

    fun blockChanged(pos: BlockPos) {
        searches.forEach { it.blockChanged(pos) }
    }

    /**
     * Whether to run to [goal]. An agent, which has a guard, always walks: its skills take a player that stands for
     * stuck and its hops for falls.
     */
    private fun choose(goal: Vec3, straight: Boolean) {
        val chosen = this.goal
        when {
            context.options().speedrun == null || context.guard != null -> halt()
            chosen != null && chosen.closerThan(goal, GOAL_MOVED) -> Unit
            chosen != null && chosen.closerThan(goal, OTHER_GOAL) -> enter(Phase.Walking, goal)
            !straight && canRun(goal) -> enter(Phase.Stopping(), goal)
            else -> halt()
        }
    }

    private fun canRun(goal: Vec3): Boolean =
        canSprint && player.position().closerThan(goal, context.options().maxLength) && canStop()

    /**
     * Whether the player comes to rest on the ground once it lets go of the keys, instead of sliding off an edge.
     */
    private fun canStop(): Boolean {
        if (!player.onGround()) {
            return false
        }
        val motion = body.motionState()
        return (0 until MAX_SLIDE).all {
            motion.tick(body.movementYRot, 0, 0, jump = false, sprint = false)
            motion.onGround
        }
    }

    private fun enter(phase: Phase, goal: Vec3? = this.goal) {
        search?.cancel()
        this.goal = goal
        this.phase = phase
    }

    private fun stop(phase: Phase.Stopping, destination: Destination, goal: Vec3) {
        stand(body.movementYRot, goal, destination.radius)
        if (player.deltaMovement.horizontalDistanceSqr() == 0.0) {
            val search = search(destination, context.options().speedrun ?: return enter(Phase.Walking))
            enter(Phase.Planning(player.position(), body.movementYRot, search))
        } else if (++phase.ticks > MAX_SLIDE) {
            enter(Phase.Walking)
        }
    }

    private fun stand(yRot: Float, goal: Vec3, radius: Double) {
        body.look(ViewRotation(yRot, player.xRot), LookPurpose.STEER)
        context.route.searching(player.position(), goal, radius)
    }

    /**
     * Waits for the search and for the player to end its meal.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun plan(phase: Phase.Planning, destination: Destination, goal: Vec3) {
        stand(phase.yRot, goal, destination.radius)
        val isDone = phase.search.tick()
        val isMoved = !player.position().closerThan(phase.start, MAX_PUSH)
        if (!isMoved && (!isDone || player.isUsingItem && ++phase.ticks <= MAX_MEAL)) {
            return
        }
        val run = phase.search.run
        enter(if (isMoved || run == null || run.ticks.isEmpty()) Phase.Walking else Phase.Playing(run))
        context.logger.debug("Running to {} in {} ticks", goal, run?.ticks?.size)
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun play(phase: Phase.Playing) {
        val ticks = phase.run.ticks
        if (phase.next < 0) {
            advanceTurn(phase, ticks.first().yRot)
        }
        if (phase.next == ticks.size || !isOnRun(phase.run, phase.next)) {
            context.logger.debug("Run to {} ended at {}", goal, player.position())
            enter(Phase.Walking)
            return
        }
        val view = ticks[(phase.next + lead).coerceIn(ticks.indices)]
        val xRot = if (phase.run.swims) 0f else player.xRot
        body.look(ViewRotation(view.yRot, xRot), LookPurpose.STEER)
        if (phase.next >= 0) {
            val tick = ticks[phase.next++]
            val keys = getDirectionalInputForYRot(tick.forward, tick.strafe, body.inputYRot, tick.yRot)
            body.press(keys.withKeys(tick.isJumping, sneak = tick.isSneaking, sprint = tick.isForward), exact = true)
        }
        context.route.following(phase.run.points, this)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun advanceTurn(phase: Phase.Playing, target: Float) {
        val left = abs(Mth.wrapDegrees(target - body.movementYRot))
        when {
            left <= body.viewStep + 0.01f -> phase.next = 0
            left < phase.turnLeft - 0.01f -> {
                phase.turnLeft = left
                phase.stalled = 0
            }
            ++phase.stalled >= TURN_TICKS -> phase.next = 0
        }
    }

    /**
     * Whether the player is where [run] has it before tick [next] and, on the ground, gets on along it from there.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun isOnRun(run: Run, next: Int): Boolean {
        val place = run.ticks.getOrNull(next - 1)?.position ?: run.points.first()
        return when {
            !player.position().closerThan(place, MAX_DRIFT) -> false
            next < 0 || !player.onGround() -> true
            else -> canSprint && hasTurned(run, next) && run.canFollow(body.motionState(), next)
        }
    }

    /**
     * Whether the body faces the yaw asked for a tick ago, which one with a slow turn speed does not.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun hasTurned(run: Run, next: Int): Boolean =
        abs(Mth.wrapDegrees(run.ticks[(next - 1 + lead).coerceAtLeast(0)].yRot - body.movementYRot)) < MAX_TURN_LEFT

    private sealed interface Phase {

        data object Walking : Phase

        /**
         * Coming to rest for [ticks] so far.
         */
        class Stopping(var ticks: Int = 0) : Phase

        /**
         * Standing at [start], facing [yRot], for the [search] and then for [ticks] so far to end a meal.
         */
        class Planning(val start: Vec3, val yRot: Float, val search: RunSearch, var ticks: Int = 0) : Phase

        /**
         * On [run], tick [next] of which comes next. Below 0 the player still turns to where it starts.
         *
         * @agent claude-opus-5-6
         * @agent gemini-4-neon
         */
        class Playing(
            val run: Run,
            var next: Int = -1,
            var turnLeft: Float = Float.MAX_VALUE,
            var stalled: Int = 0,
        ) : Phase
    }

    private companion object {
        const val GOAL_MOVED = 1.5

        /**
         * How far at once a goal changes to another one instead of moving.
         */
        const val OTHER_GOAL = 4.0
        const val MAX_SLIDE = 40
        const val MAX_MEAL = 40
        const val TURN_TICKS = 5
        const val MAX_PUSH = 0.1
        const val MAX_DRIFT = 1.0
        const val MAX_TURN_LEFT = 5f
    }
}
