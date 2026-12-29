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
import net.ccbluex.agent.navigation.safeFall
import net.ccbluex.agent.navigation.withKeys
import net.ccbluex.agent.pathfinder.route.BackgroundSearch
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.run.Course
import net.ccbluex.agent.pathfinder.run.RouteSearch
import net.ccbluex.agent.pathfinder.run.Run
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Runs to goals for a walking navigator that [net.ccbluex.agent.navigation.Options.canSpeedrun]: the player stands
 * while [RouteSearch]es work out the way, then plays the quickest [Run] tick for tick. The walk goes on to a goal no
 * run is found to, one that moves, and where the player leaves the run or is moved before it.
 *
 * @agent claude-opus-5-6
 */
internal class Running(private val context: NavigationContext) : Progress {

    private val body = context.body
    private val player get() = body.player
    private val searches = List(SEARCHES) { BackgroundSearch<Run>({ body.level }) }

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
            return playing.run.ahead(playing.next)
        }

    private val canSprint: Boolean
        get() = player.foodData.foodLevel > MIN_SPRINT_FOOD

    /**
     * Ticks before a key the view has to be asked for: a server turns a bot before it moves it.
     */
    private val lead: Int
        get() = if (body.traits.navigatesInMovementTick) 0 else 1

    /**
     * How far the view turns in a tick: on a client as far as quick players turn it, a bot on a server turns slower.
     */
    private val maxTurn: Float
        get() = if (body.traits.navigatesInMovementTick) 90f else 40f

    override fun head(partialTicks: Float): Vec3 = player.getPosition(partialTicks)

    /**
     * One tick towards [goal], within [radius]; false to walk. A goal [straight] ahead is walked to.
     */
    fun navigate(goal: Vec3, radius: Double, straight: Boolean): Boolean {
        if (phase !is Phase.Playing || canStop()) {
            choose(goal, straight)
        }
        when (val phase = phase) {
            Phase.Walking -> Unit
            is Phase.Stopping -> stop(phase, goal, radius)
            is Phase.Planning -> plan(phase, goal, radius)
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
            !context.options().canSpeedrun || context.guard != null -> halt()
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
        searches.forEach { it.cancel() }
        this.goal = goal
        this.phase = phase
    }

    private fun stop(phase: Phase.Stopping, goal: Vec3, radius: Double) {
        stand(body.movementYRot, goal, radius)
        if (player.deltaMovement.horizontalDistanceSqr() == 0.0) {
            val planning = Phase.Planning(player.position(), body.movementYRot)
            enter(planning)
            search(planning, goal, radius)
        } else if (++phase.ticks > MAX_SLIDE) {
            enter(Phase.Walking)
        }
    }

    private fun stand(yRot: Float, goal: Vec3, radius: Double) {
        body.look(ViewRotation(yRot, player.xRot), LookPurpose.STEER)
        context.route.searching(player.position(), goal, radius)
    }

    private fun search(from: Phase.Planning, goal: Vec3, radius: Double) {
        val traits = MotionTraits.capture(player)
        val maxFall = context.safeFall()
        val viewStep = body.viewStep
        val maxTurn = this.maxTurn
        val destination = NearDestination(goal, radius)
        val region = destination.region(from.start, context.options().maxLength, VERTICAL_MARGIN)
        val deadline = System.nanoTime() + SEARCH_NANOS
        searches.forEachIndexed { index, search ->
            search.request(goal, region) { terrain ->
                val course = Course(
                    terrain = terrain, position = from.start, yRot = from.yRot, goal = destination,
                    traits = traits, maxFall = maxFall, viewStep = viewStep, maxTurn = maxTurn,
                )
                RouteSearch(course, seed = index.toLong(), deadline)
            }
        }
    }

    /**
     * Waits for the searches and for the player to end its meal.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun plan(phase: Phase.Planning, goal: Vec3, radius: Double) {
        stand(phase.yRot, goal, radius)
        val outcomes = searches.map { it.poll() }
        val isMoved = !player.position().closerThan(phase.start, MAX_PUSH)
        if (!isMoved && (Outcome.Searching in outcomes || player.isUsingItem) && ++phase.ticks <= MAX_WAIT) {
            return
        }
        val run = outcomes.filterIsInstance<Outcome.Found<Run>>().map { it.value }
            .minWithOrNull(compareBy<Run> { outerEntryTick(it, goal, radius) }.thenBy { it.ticks.size })
        enter(if (isMoved || run == null) Phase.Walking else Phase.Playing(run, next = -TURN_TICKS))
        context.logger.debug("Running to {} in {} ticks", goal, run?.ticks?.size)
    }

    /**
     * Earliest 1-based tick index where [run] enters the outer goal zone, preferring earliest arrival before
     * comparing follow-through length.
     *
     * @agent gemini-4-neon
     */
    private fun outerEntryTick(run: Run, goal: Vec3, radius: Double): Int {
        val outerRadius = radius + PlayerMotion.HALF_WIDTH
        val radiusSqr = outerRadius * outerRadius
        for (i in run.ticks.indices) {
            val p = run.ticks[i].position
            val dx = p.x - goal.x
            val dz = p.z - goal.z
            val dy = p.y - goal.y
            if (dx * dx + dz * dz < radiusSqr && dy >= -radius && dy <= radius + PlayerMotion.HEIGHT) {
                return i + 1
            }
        }
        return run.ticks.size
    }

    private fun play(phase: Phase.Playing) {
        val ticks = phase.run.ticks
        if (phase.next == ticks.size || !isOnRun(phase.run, phase.next)) {
            context.logger.debug("Run to {} ended at {}", goal, player.position())
            enter(Phase.Walking)
            return
        }
        val view = ticks[(phase.next + lead).coerceIn(ticks.indices)]
        body.look(ViewRotation(view.yRot, player.xRot), LookPurpose.STEER)
        ticks.getOrNull(phase.next++)?.let { tick ->
            val keys = getDirectionalInputForYRot(tick.forward, tick.strafe, body.inputYRot, tick.yRot)
            body.press(keys.withKeys(tick.isJumping, sneak = false, sprint = tick.isForward), exact = true)
        }
        context.route.following(phase.run.points, this)
    }

    /**
     * Whether the player is where [run] has it before tick [next] and, on the ground, gets on along it from there.
     */
    private fun isOnRun(run: Run, next: Int): Boolean {
        val place = run.ticks.getOrNull(next - 1)?.position ?: run.points.first()
        return when {
            !player.position().closerThan(place, MAX_DRIFT) -> false
            next < 0 || !player.onGround() -> true
            else -> canSprint && hasTurned(run.ticks[next].yRot) && run.canFollow(body.motionState(), next)
        }
    }

    /**
     * Whether a server bot faces [yRot] as it was asked to a tick ago, which one with a slow turn speed does not.
     */
    private fun hasTurned(yRot: Float): Boolean =
        lead == 0 || abs(Mth.wrapDegrees(yRot - body.movementYRot)) < MAX_TURN_LEFT

    private sealed interface Phase {

        data object Walking : Phase

        /**
         * Coming to rest for [ticks] so far.
         */
        class Stopping(var ticks: Int = 0) : Phase

        /**
         * Standing at [start], facing [yRot], for [ticks] so far, while the run is worked out.
         */
        class Planning(val start: Vec3, val yRot: Float, var ticks: Int = 0) : Phase

        /**
         * On [run], tick [next] of which comes next. Below 0 the player still turns to where it starts.
         */
        class Playing(val run: Run, var next: Int) : Phase
    }

    private companion object {
        const val SEARCHES = 3
        const val GOAL_MOVED = 1.5

        /**
         * How far at once a goal changes to another one instead of moving.
         */
        const val OTHER_GOAL = 4.0
        const val MAX_SLIDE = 40
        const val MAX_WAIT = 400
        const val TURN_TICKS = 5
        val SEARCH_NANOS = TimeUnit.SECONDS.toNanos(18)
        const val MAX_PUSH = 0.1
        const val MAX_DRIFT = 1.0
        const val MAX_TURN_LEFT = 5f
        const val VERTICAL_MARGIN = 16
    }
}
