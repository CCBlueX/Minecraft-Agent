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
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.navigation.Bridging
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.entity.Attributes
import kotlin.math.floor

/**
 * Crosses the [Bridge] a walk places as a player does, with the [Bridging] method picked for it: which keys, where
 * the view holds and when to click, every tick. A block the server refuses ends a fast method on that bridge for
 * Ninja, and Ninja for placing each floor standing at the edge, which the [Follower] does itself.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Crossing(
    private val context: NavigationContext,
    private val actions: BlockActions,
    private val check: StepCheck,
    stride: Stride,
) {

    private val body get() = context.body
    private val player get() = body.player
    private val targets = BlockTargets(context)
    private val telly = Telly(context, actions, check)
    private val edge = CrossingEdge(context, actions, targets, stride)

    private var bridge: Bridge? = null

    /**
     * The method crossing the bridge, null once it fell back to placing each floor standing at the edge.
     */
    var method: Bridging? = null
        private set

    private var rejections = 0
    private var refused = false

    /**
     * The view held while crossing, null while not crossing.
     */
    var view: ViewRotation? = null
        private set

    /**
     * The block placed or waited for this tick, null while only walking.
     */
    var acting: BlockPos? = null
        private set

    /**
     * Whether a method crosses the bridge step [index] of [steps] is part of; picks one for a new bridge.
     */
    fun takes(steps: List<Step>, index: Int): Boolean {
        val found = Bridge.at(steps, index)
        if (found == null) {
            clear()
            return false
        }
        if (found.to != bridge?.to) {
            val sneakingSpeed = player.getAttributeValue(Attributes.SNEAKING_SPEED)
            val canSprint = player.motionTraits().canSprint
            method = context.options().bridging.pick(found, context.options().riskyBridges, sneakingSpeed, canSprint)
            edge.resetForBridge()
            rejections = actions.rejections
            refused = false
            context.logger.debug("Crossing a bridge of {} blocks with {}", found.length, method)
        }
        bridge = found

        if (actions.rejections > rejections && method != null) {
            rejections = actions.rejections
            refused = true
            val fallback = Bridging.NINJA.takeUnless { method == it || found.rises }
            context.logger.info("{} falls back to {} after a refused block", method, fallback ?: "the edge")
            method = fallback
        }
        if (method == null) {
            view = null
        }
        return method != null
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun clear() {
        bridge = null
        method = null
        rejections = 0
        refused = false
        view = null
        acting = null
        edge.clear()
        telly.clear()
    }

    /**
     * One tick across step [index] of [steps]; [takes] said a method crosses it.
     */
    fun tick(keys: MovementKeys, frameYRot: Float, steps: List<Step>, index: Int): Movement {
        val bridge = checkNotNull(bridge)
        val method = checkNotNull(method)
        edge.countPlacement(method)
        edge.tickDoubleTap()
        acting = null
        if (method == Bridging.TELLY) {
            return telly.tick(keys, frameYRot, steps, bridge, method.xRot).also {
                view = telly.view
                acting = telly.acting
            }
        }
        val step = steps[index]
        return if (step.isRisingBridge) {
            rise(keys, frameYRot, step, method, bridge)
        } else {
            level(keys, frameYRot, steps, index, method, bridge)
        }
    }

    private fun level(
        keys: MovementKeys,
        frameYRot: Float,
        steps: List<Step>,
        index: Int,
        method: Bridging,
        bridge: Bridge,
    ): Movement {
        val view = backView(method, bridge, method.xRot).also { view = it }
        val step = steps[index]
        var target = step
        var floor = step.places.firstOrNull { !check.isPlaced(it) }
        val unconfirmed = step.places.firstOrNull(actions::isUnconfirmed)
        if (floor == null && unconfirmed != null) {
            if (waits(method)) {
                return hold(keys, frameYRot, step, unconfirmed)
            }
            steps.getOrNull(index + 1)?.takeIf { index + 1 < bridge.end && it.isBridge }?.let { next ->
                target = next
                floor = next.places.firstOrNull { !check.isPlaced(it) }
            }
        }

        val position = player.position()
        keys.directionalInput = getDirectionalInputTowards(tapped(target, method, bridge, position), frameYRot)
        keys.jump = false
        val pending = floor
        keys.sneak = method.sneaksThroughout || edge.sneaksAtEdge(keys, target, pending, method)
        if (pending != null) {
            val ready = !waits(method) || target.canClickFloor(body, keys, frameYRot, method.sneaksThroughout)
            actions.place(pending, ready, held = edge.aim(pending, view))
            acting = pending
        }
        edge.hop(keys, method)
        return Movement(target.feet)
    }

    private fun rise(keys: MovementKeys, frameYRot: Float, step: Step, method: Bridging, bridge: Bridge): Movement {
        val (low, high) = step.places
        val position = player.position()
        keys.directionalInput = getDirectionalInputTowards(step.feet.subtract(position), frameYRot)
        keys.jump = false
        val view = backView(method, bridge, if (check.isPlaced(low)) STACK_X_ROT else method.xRot).also { view = it }
        when {
            !check.isPlaced(low) -> {
                keys.sneak = edge.sneaksAtEdge(keys, step, low, Bridging.NINJA)
                val ready = !waits(method) || step.canClickFloor(body, keys, frameYRot, sneaks = false)
                actions.place(low, ready, held = edge.aim(low, view))
                acting = low
            }

            waits(method) && actions.isUnconfirmed(low) -> return hold(keys, frameYRot, step, low)
            !check.isPlaced(high) -> placeRiseHigh(keys, step, position, high, view)
            waits(method) && actions.isUnconfirmed(high) -> return hold(keys, frameYRot, step, high)
            else -> {
                keys.jump = wantsJump(step, player)
                keys.sneak = !player.onGround() && player.deltaMovement.y < 0.0
            }
        }
        return Movement(step.feet)
    }

    private fun placeRiseHigh(keys: MovementKeys, step: Step, position: Vec3, high: BlockPos, view: ViewRotation) {
        actions.place(high, ready = true, held = view)
        acting = high
        when {
            !player.onGround() -> keys.sneak = player.deltaMovement.y < 0.0
            step.pastEdge(position) < -EDGE_REACH -> keys.sneak = true
            player.deltaMovement.horizontalDistance() > STILL -> {
                keys.directionalInput = Input.EMPTY
                keys.sneak = true
            }
            else -> keys.jump = true
        }
    }

    /** @agent claude-opus-5-6 */
    private fun hold(keys: MovementKeys, frameYRot: Float, step: Step, pos: BlockPos): Movement {
        val below = pos.y < step.from.y
        keys.directionalInput = if (below) {
            step.holdBack(player.position(), player.deltaMovement, player.bbWidth / 2.0, frameYRot)
        } else {
            Input.EMPTY
        }
        keys.jump = false
        keys.sneak = keys.directionalInput == Input.EMPTY || method?.sneaksThroughout == true
        acting = pos
        return Movement(step.feet)
    }

    private fun tapped(target: Step, method: Bridging, bridge: Bridge, position: Vec3): Vec3 {
        val toward = target.feet.subtract(position)
        val dx = target.to.x - target.from.x
        val dz = target.to.z - target.from.z
        val along = position.x * dx + position.z * dz
        val side = method.tap(edge.placedCount, along - floor(along), bridge.turnAfter)
        if (side == 0 || toward.horizontalDistanceSqr() < MIN_TAP_DISTANCE) {
            return toward
        }
        val ahead = toward.normalize()
        return Vec3(ahead.x - dz * side, 0.0, ahead.z + dx * side)
    }

    private fun backView(method: Bridging, bridge: Bridge, xRot: Float): ViewRotation {
        val offset = if (bridge.isStraight) method.yRotOffset else 0f
        return ViewRotation(Mth.wrapDegrees(bridge.yRot + HALF_TURN + offset), xRot)
    }

    private fun waits(method: Bridging) =
        refused || !context.options().riskyBridges && !method.clicksPastEdge && !edge.resets(method)

    private companion object {
        const val HALF_TURN = 180f
        const val STACK_X_ROT = 84f
        const val STILL = 0.1
        const val EDGE_REACH = 0.2
        const val MIN_TAP_DISTANCE = 0.01
    }
}
