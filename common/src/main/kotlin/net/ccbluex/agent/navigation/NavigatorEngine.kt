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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.isMoving
import net.ccbluex.agent.navigation.walk.BlockActions
import net.ccbluex.agent.navigation.walk.Follower
import net.ccbluex.agent.navigation.walk.PlacedBlock
import net.ccbluex.agent.navigation.walk.Planning
import net.ccbluex.agent.navigation.walk.Setbacks
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Entity
import org.slf4j.LoggerFactory
import java.util.concurrent.Executor
import kotlin.math.max

/**
 * Runtime state and tick coordination backing [Navigator].
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class NavigatorEngine(
    private val body: Body,
    options: () -> Options,
    listener: Listener,
    executor: Executor,
) {

    val tickBody = TickBody(body, options = options)
    val context =
        NavigationContext(tickBody, RouteReport(listener), options, listener, LoggerFactory.getLogger(LOGGER), executor)
    private val player get() = body.player

    private val lookAhead = LookAhead(context)
    private var viewTurned = false
    private val actions = BlockActions(context)
    private val follower = Follower(context, actions)
    private val heading = Heading(context, follower, actions, lookAhead)
    private val planning = Planning(context, follower, actions.unbreakable)
    val course = Course(context, lookAhead, actions, follower, heading, planning)
    private val snacking = Snacking(context)

    var lastInput: Input = Input.EMPTY
        private set
    private val keys = MovementKeys()
    private val keystrokes = Keystrokes()
    private val setbacks = Setbacks()
    private var ticks = 0L
    private var tickStart: Vec3? = null

    /**
     * Ticks left to hold on to the edge of a bridge the walk ended on.
     */
    private var brakeTicks = 0
    var strandedTicks = 0
        private set

    val isActing: Boolean
        get() = actions.isActive

    val isBuilding: Boolean
        get() = actions.isActive || follower.path != null && follower.building

    val bridgeAhead: Int
        get() = if (follower.path != null) follower.bridgeAhead else 0

    val placesAhead: List<BlockPos>
        get() = if (follower.path != null) follower.remainingPlaces else emptyList()

    val bridgeYRot: Float?
        get() = follower.bridgeYRot

    val overshoots: Int
        get() = follower.overshoots

    val slowdown: String?
        get() {
            val goal = course.lastGoal ?: return null
            return when {
                player.position().closerThan(goal, APPROACH_DISTANCE) -> "approach"
                follower.path != null && follower.turnAhead(TURN_LOOK) > SHARP_TURN -> "turn"
                else -> null
            }
        }

    val placement: PlacedBlock?
        get() = actions.placement

    fun movementRotation(): ViewRotation = heading.rotation(lastInput)

    /**
     * @agent claude-opus-5-6
     */
    fun navigate(destination: Destination): Boolean {
        val looksLater = follower.look != null && !body.traits.navigatesInMovementTick
        startTick(looksNow = !looksLater)
        keys.release()
        val plainWalk = course.move(keys, destination)
        if (looksLater || follower.look != null && !body.traits.navigatesInMovementTick) heading.lookAlongPath()
        snacking.tick(isBuilding || course.isRunning)
        strandedTicks = if (course.isStranded) strandedTicks + 1 else 0
        val pressed = tickBody.takePressed()
        val input = if (context.shouldStand) Input.EMPTY else pressed ?: keys.toInput(sprint = false)
        val sprint = heading.sprint && input.isMoving
        finishTick(
            if (sprint) input.withKeys(input.jump, input.shift, sprint = true) else input,
            exact = !plainWalk || pressed != null && tickBody.pressedExact,
        )
        return plainWalk
    }

    fun halt() {
        startTick()
        clearWalk()
        snacking.stop()
        releaseKeys()
    }

    /**
     * Halts for a tick nothing else moves the player in, holding on to the edge of a bridge the walk ended on.
     *
     * @agent claude-opus-5-6
     */
    fun rest() {
        val left = if (course.isBridging) 10 else brakeTicks
        halt()
        brakeTicks = max(0, left - 1)
        if (brakeTicks > 0 && course.isOverEdge) {
            finishTick(Input.EMPTY.withKeys(jump = false, sneak = true, sprint = false), exact = true)
        }
    }

    fun idleForPress(keys: Input, exact: Boolean) {
        startTick()
        clearWalk()
        snacking.stop()
        finishTick(keys, exact)
    }

    fun stop() {
        rest()
        setbacks.clear()
        planning.forgetStuckSpots()
        lookAhead.reset()
    }

    fun levelChanged() {
        snacking.stop()
        setbacks.clear()
        clearWalk()
        releaseKeys()
        planning.forgetStuckSpots()
        lookAhead.reset()
        actions.levelChanged()
        planning.levelChanged()
        course.levelChanged()
    }

    fun positionCorrected() {
        val refused = tickStart ?: player.position()
        val surface = if (player.onGround()) "on the ground" else "in the air"
        context.logger.debug("Set back from {} moving {} {}", refused, player.deltaMovement, surface)
        follower.positionCorrected()
        setbacks.refused(refused, ticks).forEach(planning::stuckAt)
    }

    fun blockChanged(pos: BlockPos) {
        planning.blockChanged(pos)
        course.blockChanged(pos)
    }

    fun blockConfirmed(pos: BlockPos, state: BlockState) {
        if (actions.answer(pos, state)) {
            planning.stuckAt(pos)
        }
    }

    fun breakRefused() {
        actions.breakRefused()?.let(planning::stuckAt)
    }

    fun lookAt(point: Vec3) = lookAhead.aim(point)

    fun turnView() {
        lookAhead.tick()
        viewTurned = true
    }

    fun canHit(entity: Entity): Boolean = context.options().canClickThroughBlocks || body.sees(entity)

    fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean = tickBody.useItemOn(hand, hit)

    fun startDestroy(pos: BlockPos, face: Direction): Boolean = tickBody.startDestroy(pos, face)

    fun continueDestroy(pos: BlockPos, face: Direction): Boolean = tickBody.continueDestroy(pos, face)

    fun canClick(pos: BlockPos, face: Direction): Boolean = tickBody.canClick(pos, face)

    private fun startTick(looksNow: Boolean = true) {
        ticks++
        brakeTicks = 0
        context.shouldStand = false
        context.gaze.tick()
        tickStart = player.position()
        if (!viewTurned) {
            lookAhead.tick()
        }
        viewTurned = false
        if (isBuilding) {
            snacking.stop()
        }
        actions.tick()
        actions.aim()
        if (looksNow) heading.lookAlongPath()
    }

    private fun clearWalk() {
        strandedTicks = 0
        course.halt()
        tickBody.takePressed()
        body.safeWalk = false
    }

    private fun releaseKeys() {
        keystrokes.reset()
        lastInput = Input.EMPTY
        context.isMoving = false
    }

    /**
     * Presses [input]. A player that stops before or after a run is held at edges, as it slides on with its momentum.
     *
     * @agent claude-opus-5-6
     */
    private fun finishTick(input: Input, exact: Boolean) {
        val options = context.options()
        val timed = keystrokes.press(input, exact, options.minPressTicks, options.minReleaseTicks)
        val path = follower.path
        val isStopping = options.speedrun != null && path == null && !input.isMoving && !course.isRunning
        body.safeWalk = course.isHoldingShore || isStopping || path != null && follower.safeWalk
        val guarded = context.guard?.invoke(timed) ?: timed
        lastInput = guarded
        context.isMoving = guarded.isMoving
        body.press(guarded, exact || guarded != timed)
    }

    private companion object {
        const val LOGGER = "Agent/Navigator"
        const val SHARP_TURN = 45f
        const val TURN_LOOK = 4.0
        const val APPROACH_DISTANCE = 4.0
    }
}
