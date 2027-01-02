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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.natives.WalkStatus
import net.ccbluex.agent.navigation.FollowState
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Progress
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.world.Input

/**
 * Walks a [Route] step by step through movement keys, mining, placing and opening with [actions] on the way, and
 * crosses the bridges it places with a [Crossing]. While another feature places bridge floors, level bridges
 * are run across at full speed and the floor is left to it.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L175-L397)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class Follower(
    private val context: NavigationContext,
    private val actions: BlockActions,
) : Progress {

    private val player get() = context.body.player
    private val level get() = context.body.level
    private val water = Swimming(context)

    val stride = Stride()
    private val hops = Hops(context, stride)
    private val check = StepCheck(context, actions)
    private val overshoot = Overshoot(context)
    private val crossing = Crossing(context, actions, check, stride)
    private val route = FollowerRoute(context, check)
    private val native = NativeWalk(context, actions)

    val path: Route? get() = route.path
    val isFinished: Boolean get() = route.isFinished

    /**
     * The block the step given up last leads into.
     */
    var stuckAt: BlockPos? = null
        private set

    private var movement = Movement.NONE
    private var isClear = true

    val target get() = movement.target
    val sprint get() = movement.sprint
    val dive get() = movement.dive
    val isPlainWalk get() = movement.isPlainWalk
    val safeWalk get() = movement.safeWalk
    val isJumping: Boolean get() = route.step?.jump != null
    val building: Boolean get() = route.building
    val nextBlock: BlockPos? get() = route.nextBlock
    val view: ViewRotation? get() = crossing.view

    /**
     * Where to look for the keys of the next tick, as the library planned them.
     */
    val look: ViewRotation? get() = movement.look
    val bridgeAhead: Int get() = route.bridgeAhead
    val swimAhead: List<Step> get() = route.swimAhead

    private var bridgeLine: BridgeLine? = null
    val bridgeYRot: Float? get() = bridgeLine?.heading
    val bridgeTarget: Vec3? get() = bridgeLine?.to
    val remainingBreaks: List<BlockPos> get() = route.remainingBreaks
    val remainingPlaces: List<BlockPos> get() = route.remainingPlaces
    val overshoots: Int get() = overshoot.count

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun follow(path: Route, startIndex: Int) {
        stuckAt = null
        isClear = false
        route.follow(path, startIndex)
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun clear() {
        if (isClear) return
        isClear = true
        movement = Movement.NONE
        stuckAt = null
        stride.resetSample()
        hops.clear()
        bridgeLine = null
        crossing.clear()
        native.clear()
        route.clear()
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun positionCorrected() {
        stride.reset()
        hops.clear()
        native.clear()
        route.resetProgress()
    }

    fun isOffPath(): Boolean = route.isOffPath()

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun tick(keys: MovementKeys, frameYRot: Float): FollowState {
        if (native.isWalking) stride.skip(player) else stride.tick(player, pressedSprint = movement.sprint)
        movement = Movement.NONE
        return walkNatively(keys, frameYRot) ?: tickStep(keys, frameYRot)
    }

    /**
     * A tick of the steps the library walks; null for one that is left to the rest of this class.
     *
     * @agent claude-opus-5-6
     */
    private fun walkNatively(keys: MovementKeys, frameYRot: Float): FollowState? {
        if (!native.isWalking) route.advance()
        val step = route.step
        val needsAir = water.breathes() || step?.isUnderWater == true && water.isShortOfAir()
        val isTaken = actions.isActive && !actions.isGuided || step != null && actions.awaitsAnswer(step)
        if (step == null || isTaken || needsAir) return null
        val status = route.path?.let { native.tick(keys, frameYRot, it, route.index) }
        if (status != null && status != WalkStatus.CUT) route.skipTo(native.index)
        return when (status) {
            WalkStatus.MOVING, WalkStatus.ARRIVED -> {
                val aim = native.aim
                if (aim == null) actions.idle() else actions.guide(step.to, aim)
                bridgeLine = null
                hops.clear()
                movement = native.movement
                when {
                    status == WalkStatus.ARRIVED -> FollowState.FINISHED
                    aim != null -> FollowState.ACTING
                    else -> FollowState.WALKING
                }
            }
            WalkStatus.STUCK -> {
                standStill(keys)
                giveUp(route.step ?: step)
            }
            WalkStatus.CUT -> {
                tickStep(keys, frameYRot)
                giveUp(native.cut ?: step)
            }
            WalkStatus.BLOCKED, WalkStatus.LOST, null -> null
        }
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun tickStep(keys: MovementKeys, frameYRot: Float): FollowState {
        val index = route.index
        route.advance()
        if (route.index != index) stuckAt = null
        val step = route.step ?: run {
            actions.idle()
            standStill(keys)
            return FollowState.FINISHED
        }
        if (step.isBridge && context.options().placesBridgeFloors) {
            crossing.clear()
            return crossBridge(keys, frameYRot)
        }
        bridgeLine = null
        return followStep(keys, frameYRot, step)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun followStep(keys: MovementKeys, frameYRot: Float, step: Step): FollowState {
        if (step.places.isNotEmpty() && actions.rejectedInRow >= MAX_REJECTIONS) {
            actions.forgetRejections()
            actions.idle()
            standStill(keys)
            return giveUp(step)
        }
        if ((step.isBridge || step.isRisingBridge) && player.y < step.from.y - 1.0) {
            return handleBridgeFall(keys, step)
        }
        val steps = checkNotNull(route.path).steps
        if (crossing.takes(steps, route.index)) {
            movement = crossing.tick(keys, frameYRot, steps, route.index)
            val acting = crossing.acting
            return if (acting == null) walked(step) else act(acting, step)
        }
        return actOrWalk(keys, frameYRot, step)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun handleBridgeFall(keys: MovementKeys, step: Step): FollowState {
        crossing.clear()
        actions.idle()
        standStill(keys)
        if (!player.isStable || stuckAt == step.to) {
            return FollowState.WALKING
        }
        context.logger.info("Fell off the bridge before {}", step.to)
        return giveUp(step)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun actOrWalk(keys: MovementKeys, frameYRot: Float, step: Step): FollowState {
        val pendingBreak = step.breaks.firstOrNull { !check.isCleared(it) }
        val pendingPlace = step.places.firstOrNull { !check.isPlaced(it) }
        val unconfirmedPlace = step.places.firstOrNull(actions::isUnconfirmed)
        val pendingOpen = step.opens.firstOrNull { !check.isOpen(it) || actions.isOpenUnconfirmed(it) }
        return when {
            pendingBreak != null -> {
                standStill(keys)
                actions.mine(pendingBreak)
                act(pendingBreak, step)
            }
            pendingPlace != null -> {
                place(keys, frameYRot, step, pendingPlace)
                act(pendingPlace, step)
            }
            unconfirmedPlace != null && check.isCleared(unconfirmedPlace.below()) -> {
                holdUnconfirmed(keys, frameYRot, step, unconfirmedPlace)
                act(unconfirmedPlace, step)
            }
            pendingOpen != null -> {
                standStill(keys)
                keys.jump = player.isInWater || player.onClimbable()
                actions.open(pendingOpen)
                act(pendingOpen, step)
            }
            else -> walk(keys, frameYRot, step)
        }
    }

    private fun holdUnconfirmed(keys: MovementKeys, frameYRot: Float, step: Step, pos: BlockPos) {
        actions.idle()
        standStill(keys)
        if (pos.y < step.from.y) {
            keys.directionalInput = step.holdBack(player.position(), player.deltaMovement, frameYRot)
        }
        holdAtEdge(keys, step, pos)
    }

    private fun walk(keys: MovementKeys, frameYRot: Float, step: Step): FollowState {
        actions.idle()
        route.progress.acting = null
        movement = move(keys, frameYRot, step)

        val progress = route.progress
        val stuck = if (step.jump != null) {
            ++progress.jumpTicks >= JUMP_TICKS || progress.leap.hopeless
        } else {
            progress.watch.stalls(player.position().distanceTo(step.feet)) ||
                progress.isDueToPredict && !context.getsAhead(keys, frameYRot, step, movement)
        }
        return if (stuck) giveUp(step) else FollowState.WALKING
    }

    private fun walked(step: Step): FollowState {
        route.progress.acting = null
        val stalls = route.progress.watch.stalls(player.position().distanceTo(step.feet))
        return if (stalls) giveUp(step) else FollowState.WALKING
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun place(keys: MovementKeys, frameYRot: Float, step: Step, pos: BlockPos) {
        val position = player.position()
        val pillars = step.move == Move.PILLAR
        standStill(keys)
        when {
            pillars -> {
                keys.directionalInput = centerInput(position, step.feet, frameYRot)
                keys.jump = player.onGround() && player.isHeadClear(1.0)
            }
            pos.y < step.from.y -> {
                keys.directionalInput = getDirectionalInputTowards(step.feet.subtract(position), frameYRot)
                holdAtEdge(keys, step, pos, step.feet)
            }
        }
        val ready = pos.y >= step.from.y || step.canClickFloor(context.body, keys, frameYRot, sneaks = true)
        actions.place(pos, ready)
    }

    private fun holdAtEdge(keys: MovementKeys, step: Step, pos: BlockPos, target: Vec3? = null) {
        if (pos.y < step.from.y) {
            keys.sneak = true
            movement = Movement(target)
        } else {
            movement = Movement(target, safeWalk = true)
        }
    }

    private fun act(pos: BlockPos, step: Step) =
        if (route.progress.actsTooLong(pos)) giveUp(step) else FollowState.ACTING

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun crossBridge(keys: MovementKeys, frameYRot: Float): FollowState {
        actions.idle()
        route.progress.acting = null
        val steps = route.path?.steps ?: return FollowState.FINISHED
        val end = runEnd(steps, route.index) - 1
        val target = steps[end].feet
        val position = player.position()
        val left = position.horizontalDistanceTo(target)

        val start = route.index
        while (route.index <= end && left <= steps[route.index].feet.horizontalDistanceTo(target) + REACH_HORIZONTAL) {
            route.index++
        }
        if (route.index != start) {
            route.reached(steps, start)
            route.stepChanged()
            if (route.index > end) {
                bridgeLine = null
                return tickStep(keys, frameYRot)
            }
        }

        val line = bridgeLine?.takeIf { it.to.horizontalDistanceTo(target) <= LINE_KEEP }
            ?: BridgeLine(position, target).also { bridgeLine = it }
        keys.directionalInput = getDirectionalInputTowards(line.aimFrom(position).subtract(position), frameYRot)
        keys.jump = false
        keys.sneak = false
        movement = Movement(line.to, sprint = true, safeWalk = true)
        return if (route.progress.watch.stalls(left)) giveUp(steps[route.index]) else FollowState.WALKING
    }

    private fun giveUp(step: Step): FollowState {
        stuckAt = step.to
        route.resetProgress()
        return FollowState.STUCK
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun move(keys: MovementKeys, frameYRot: Float, step: Step): Movement {
        if (water.breathes() || step.isUnderWater && water.isShortOfAir()) {
            standStill(keys)
            route.progress.watch.excuse()
            return Movement.NONE
        }
        val abilities = route.path?.abilities
        val jump = step.jump
        return when {
            step.isUnderWater -> water.swim(keys, frameYRot, step)
            step.move == Move.CLIMB_UP -> context.climbUp(keys, frameYRot, step)
            step.move == Move.CLIMB_DOWN -> context.climbDown(keys, frameYRot, step)
            jump != null && abilities != null -> {
                context.leap(keys, frameYRot, step, jump, abilities, route.progress.leap, stride)
            }
            else -> walkStep(keys, frameYRot, step)
        }
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun walkStep(keys: MovementKeys, frameYRot: Float, step: Step): Movement {
        val position = player.position()
        if (player.onGround()) {
            hops.clear()
        }
        val shortcut = route.path?.takeIf { step.isPlain && player.onGround() }
            ?.shortcut(route.index, position, Terrain.live(level))
        val aim = overshoot.forwardAim(position, shortcut ?: hops.aim ?: step.feet, step, ::pointAhead)

        keys.directionalInput = step.pastPanel(player, level)?.let { getDirectionalInputTowards(it, frameYRot) }
            ?: centerInput(position, aim, frameYRot)
        keys.sneak = step.shift
        val hopping = aim !== step.feet && !leadsOntoStairs(step, level) && hops.starts(position, aim)
        val next = path?.steps?.getOrNull(route.index + 1)
        keys.jump = hopping || shouldJump(step, player) ||
            next != null && shouldJumpAhead(step, next, player, context.body.movementYRot)
        return Movement(aim, sprint = !step.shift, isPlainWalk = step.isLevelWalk, safeWalk = step.edge)
    }

    private fun standStill(keys: MovementKeys) {
        keys.directionalInput = Input.EMPTY
        keys.jump = player.isInWater
        keys.sneak = false
    }

    fun lookAhead(target: Vec3, position: Vec3, distance: Double): Vec3? =
        route.lookAhead(target, position, distance)

    fun pointAhead(position: Vec3, distance: Double): Vec3? = route.pointAhead(position, distance)

    fun turnAhead(distance: Double): Float = route.turnAhead(distance)

    override val isMoving: Boolean get() = route.step != null

    override fun head(partialTicks: Float): Vec3 = player.getPosition(partialTicks)

    override val ahead: List<Vec3> get() = route.ahead

    private companion object {
        const val MAX_REJECTIONS = 3
        const val JUMP_TICKS = 120
        const val LINE_KEEP = 1.5
    }
}
