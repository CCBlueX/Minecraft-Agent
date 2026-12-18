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
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.getDirectionalInputForYRot
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.FollowState
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Progress
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Jumps
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.Input
import kotlin.math.abs
import kotlin.math.min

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

    val path: Route? get() = route.path
    val isFinished: Boolean get() = route.isFinished

    /**
     * The block the step given up last leads into.
     */
    var stuckAt: BlockPos? = null
        private set

    private var movement = Movement.NONE

    val target get() = movement.target
    val sprint get() = movement.sprint
    val dive get() = movement.dive
    val isPlainWalk get() = movement.isPlainWalk
    val safeWalk get() = movement.safeWalk
    val building: Boolean get() = route.building
    val nextBlock: BlockPos? get() = route.nextBlock
    val view: ViewRotation? get() = crossing.view
    val bridgeAhead: Int get() = route.bridgeAhead
    val swimAhead: List<Step> get() = route.swimAhead

    /**
     * Whether the player is airborne on a straight sprint-hop where a 45° air-strafe offset yields the vanilla
     * 1.0 vs 0.98 diagonal air-acceleration boost without risking a turn or block action.
     *
     * @agent gemini-4-neon
     */
    val wantsAirStrafe: Boolean
        get() {
            val s = route.step ?: return false
            return !player.onGround() && player.deltaMovement.y > AIR_STRAFE_MIN_VY &&
                player.isSprinting && movement.sprint &&
                !building && s.jump == null && !s.shift && !s.edge &&
                (s.isPlain || s.move == Move.ASCEND || s.move == Move.FALL) &&
                turnAhead(AIR_STRAFE_LOOKAHEAD) <= AIR_STRAFE_MAX_TURN
        }

    private var bridgeLine: BridgeLine? = null
    val bridgeYRot: Float? get() = bridgeLine?.heading
    val bridgeTarget: Vec3? get() = bridgeLine?.to
    val remainingBreaks: List<BlockPos> get() = route.remainingBreaks
    val remainingPlaces: List<BlockPos> get() = route.remainingPlaces
    val overshoots: Int get() = overshoot.count

    /**
     * The continuation step a full-sprint gap jump aimed for, held in the air so [Leap] does not brake backwards.
     */
    private var runningGapAim: Vec3? = null

    fun follow(path: Route, startIndex: Int) {
        stuckAt = null
        route.follow(path, startIndex)
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun clear() {
        movement = Movement.NONE
        stuckAt = null
        hops.clear()
        runningGapAim = null
        bridgeLine = null
        crossing.clear()
        route.clear()
    }

    fun positionCorrected() {
        hops.clear()
        route.resetProgress()
    }

    fun isOffPath(): Boolean = route.isOffPath()

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun tick(keys: MovementKeys, frameYRot: Float): FollowState {
        stride.tick(player)
        movement = Movement.NONE
        return tickStep(keys, frameYRot)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun tickStep(keys: MovementKeys, frameYRot: Float): FollowState {
        route.advance()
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
            jump != null && abilities != null -> {
                tryRunningGapJump(keys, frameYRot, step, abilities)
                    ?: context.leap(keys, frameYRot, step, jump, abilities, route.progress.leap, stride)
            }
            else -> {
                runningGapAim = null
                walkStep(keys, frameYRot, step)
            }
        }
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun walkStep(keys: MovementKeys, frameYRot: Float, step: Step): Movement {
        val position = player.position()
        if (player.onGround()) {
            hops.clear()
        } else {
            hops.advanceAir(position, player.deltaMovement) { pointAhead(position, TERRAIN_HOP_LOOKAHEAD) }
        }
        val shortcut = route.path?.takeIf { step.isPlain && player.onGround() }
            ?.shortcut(route.index, position, Terrain.live(level))
        val rawAim = overshoot.forwardAim(position, shortcut ?: hops.aim ?: step.feet, step, ::pointAhead)
        val aim = if (!player.onGround() && isBehindOrNear(position, rawAim, player.deltaMovement)) {
            pointAhead(position, AIR_LOOKAHEAD) ?: rawAim
        } else {
            rawAim
        }
        val hopAim = when {
            aim !== step.feet -> aim
            canHopAcrossTerrain(step) -> pointAhead(position, TERRAIN_HOP_LOOKAHEAD)
            else -> null
        }

        keys.directionalInput = centerInput(position, aim, frameYRot)
        keys.sneak = step.shift
        val hopping = hopAim != null && !leadsOntoStairs(step, level) && hops.starts(position, hopAim)
        keys.jump = shouldJump(step, player, hopping = false) || hopping || wantsEarlyAscend(position, step)
        return Movement(aim, sprint = !step.shift, isPlainWalk = step.isLevelWalk, safeWalk = step.edge)
    }

    private fun isBehindOrNear(position: Vec3, target: Vec3, velocity: Vec3): Boolean {
        val dx = target.x - position.x
        val dz = target.z - position.z
        if (dx * dx + dz * dz <= AIR_AIM_MIN * AIR_AIM_MIN) {
            return true
        }
        return dx * velocity.x + dz * velocity.z <= 0.0
    }

    /**
     * When arriving at a parkour gap at full sprint, checks if jumping straight onto the landing step or its
     * continuation block works right now — avoiding braking backwards to hit a single landing tile.
     *
     * @agent gemini-4-neon
     */
    private fun tryRunningGapJump(
        keys: MovementKeys,
        frameYRot: Float,
        step: Step,
        abilities: WalkAbilities,
    ): Movement? {
        if (!player.onGround()) {
            return continueRunningGapAir(keys, frameYRot)
        }
        runningGapAim = null
        val candidates = if (player.isSprinting) runningGapCandidates(step) else emptyList()
        if (candidates.isEmpty()) {
            return null
        }
        return launchOrApproachGap(keys, frameYRot, candidates, abilities)
    }

    private fun continueRunningGapAir(keys: MovementKeys, frameYRot: Float): Movement? {
        val activeAir = runningGapAim ?: return null
        val position = player.position()
        val velocity = player.deltaMovement
        val dx = activeAir.x - position.x
        val dz = activeAir.z - position.z
        val passed = dx * velocity.x + dz * velocity.z <= 0.0 ||
            activeAir.horizontalDistanceTo(position) <= AIR_AIM_MIN
        val aim = if (passed) {
            (pointAhead(position, AIR_LOOKAHEAD) ?: activeAir).also { runningGapAim = it }
        } else {
            activeAir
        }
        keys.directionalInput = centerInput(position, aim, frameYRot)
        keys.jump = false
        keys.sneak = false
        return Movement(aim, sprint = true)
    }

    private fun runningGapCandidates(step: Step): List<Step> {
        val steps = route.path?.steps ?: return emptyList()
        val candidates = ArrayList<Step>(3)
        for (offset in 3 downTo 1) {
            val s = steps.getOrNull(route.index + offset) ?: continue
            val after = steps.getOrNull(route.index + offset + 1) ?: continue
            val runway = (1..offset).all { i -> steps[route.index + i].let { it.isPlain && it.to.y == step.to.y } } &&
                after.isPlain && after.to.y == step.to.y
            if (runway) {
                candidates += s
            }
        }
        return candidates
    }

    private fun launchOrApproachGap(
        keys: MovementKeys,
        frameYRot: Float,
        candidates: List<Step>,
        abilities: WalkAbilities,
    ): Movement? {
        val terrain = Terrain.live(level)
        val liveAbilities = stride.abilities(abilities, player)
        val state = PlayerMotion(terrain, liveAbilities.motion).apply { reset(player) }
        val jumps = Jumps(terrain, liveAbilities)
        val movementYRot = context.body.movementYRot
        val silentYRot = movementYRot.takeIf { it != frameYRot }

        val matched = matchGapTakeoff(terrain, jumps, state, movementYRot, candidates)
        if (matched != null) {
            val (takeOff, targetStep) = matched
            runningGapAim = targetStep.feet
            keys.directionalInput = getDirectionalInputForYRot(1, 0, frameYRot, silentYRot)
            keys.jump = true
            keys.sneak = false
            return Movement(takeOff.aim, sprint = true)
        }
        val upcoming = candidates.firstNotNullOfOrNull { targetStep ->
            jumps.fromHere(state, movementYRot, targetStep.to, targetStep.feet.y)
                ?.takeIf { it.jumps && it.takeoff > 0 }
        } ?: return null
        keys.directionalInput = getDirectionalInputForYRot(1, 0, frameYRot, silentYRot)
        keys.jump = false
        keys.sneak = false
        return Movement(upcoming.aim, sprint = true)
    }

    private fun matchGapTakeoff(
        terrain: Terrain,
        jumps: Jumps,
        state: PlayerMotion,
        movementYRot: Float,
        candidates: List<Step>,
    ) = candidates.firstNotNullOfOrNull { targetStep ->
        val playerZ = Mth.floor(player.z)
        jumps.takingOffNow(state, movementYRot, targetStep.to, targetStep.feet.y)?.let { it to targetStep }
            ?: if (abs(playerZ - targetStep.to.z) == 1 &&
                terrain.standHeight(targetStep.to.x, targetStep.to.y, playerZ) == targetStep.feet.y
            ) {
                val aligned = BlockPos(targetStep.to.x, targetStep.to.y, playerZ)
                jumps.takingOffNow(state, movementYRot, aligned, targetStep.feet.y)?.let { it to targetStep }
            } else {
                null
            }
    }

    /**
     * Whether the path continues straight ahead over plain ground or one-block drops without builds, edges, or
     * parkour run-ups, so a sprint-hop can carry momentum across uneven terrain.
     *
     * @agent gemini-4-neon
     */
    private fun canHopAcrossTerrain(step: Step): Boolean {
        if (!player.onGround() || !player.isSprinting || step.shift || step.edge) {
            return false
        }
        val steps = route.path?.steps ?: return false
        if (turnAhead(TERRAIN_HOP_LOOKAHEAD) > TERRAIN_HOP_MAX_TURN) {
            return false
        }
        val end = min(steps.size, route.index + TERRAIN_HOP_STEPS)
        if (end - route.index < 3) {
            return false
        }
        for (i in route.index until end) {
            if (!isHoppableStep(steps[i])) {
                return false
            }
        }
        return true
    }

    private fun isHoppableStep(s: Step): Boolean {
        if (s.edge || s.shift || s.jump != null) {
            return false
        }
        val plainDrop = s.move == Move.FALL && s.from.y - s.to.y in 1..3 && !s.builds && s.opens.isEmpty()
        val plainAscend = s.move == Move.ASCEND && s.to.y - s.from.y == 1 && !s.builds && s.opens.isEmpty() &&
            !leadsOntoStairs(s, level)
        return s.isPlain || plainDrop || plainAscend
    }

    /**
     * Jumps slightly early into an upcoming one-block step-up while sprinting so momentum is not lost against its face.
     *
     * @agent gemini-4-neon
     */
    private fun wantsEarlyAscend(position: Vec3, step: Step): Boolean {
        if (!step.isPlain || !player.onGround() || !player.isSprinting) {
            return false
        }
        val next = route.path?.steps?.getOrNull(route.index + 1) ?: return false
        if (next.move != Move.ASCEND || next.builds || next.opens.isNotEmpty() || leadsOntoStairs(next, level)) {
            return false
        }
        return wantsJump(next, position, stable = true, inWater = false, sprinting = true) &&
            abs(Mth.wrapDegrees(next.feet.subtract(position).yRot - context.body.movementYRot)) <= EARLY_ASCEND_FACING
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

        /**
         * Degrees the facing may be off an upcoming step-up for an early sprint jump into it.
         */
        const val EARLY_ASCEND_FACING = 25f
        const val AIR_AIM_MIN = 0.25
        const val AIR_LOOKAHEAD = 1.5
        const val TERRAIN_HOP_LOOKAHEAD = 4.0
        const val TERRAIN_HOP_MAX_TURN = 35f
        const val TERRAIN_HOP_STEPS = 4
        const val AIR_STRAFE_LOOKAHEAD = 3.5
        const val AIR_STRAFE_MAX_TURN = 30f
        const val AIR_STRAFE_MIN_VY = -0.25
    }
}
