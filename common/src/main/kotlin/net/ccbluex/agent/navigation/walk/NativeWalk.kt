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

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.natives.LiveBlocks
import net.ccbluex.agent.natives.NativeBody
import net.ccbluex.agent.natives.NativeException
import net.ccbluex.agent.natives.NativeFollower
import net.ccbluex.agent.natives.NativeHands
import net.ccbluex.agent.natives.NativeLevel
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.NativeMover
import net.ccbluex.agent.natives.NativeStatus
import net.ccbluex.agent.natives.breakTicks
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.navigation.walkingPace
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.simulation.SimulationHooks

/**
 * The steps of a route the library walks, as it simulates the next ticks of each way to press the keys. It breaks,
 * opens and pillars with [hands], and stops at bridges, which [Crossing] walks; a player it cannot foresee is not its.
 *
 * @agent claude-opus-5-6
 */
internal class NativeWalk(private val context: NavigationContext, private val hands: NativeHands) {

    private val body get() = context.body
    private val moved by lazy { NativeBody() }
    private var follower: NativeFollower? = null
    private var later = 0
    private var ticks = 0
    private var restTicks = 0
    private var rests = 0

    /**
     * Whether the last tick was walked here, which then knows best how far along the route the player is.
     */
    var isWalking = false
        private set

    /**
     * The step the player is at; that after the last one at the end.
     */
    var index = 0
        private set

    var movement = Movement.NONE
        private set

    /**
     * Where to aim at the block of this tick, null without one.
     */
    val aim: ViewRotation? get() = moved.look.takeIf { moved.isWorking }

    /**
     * The step at which the last route was cut; that route is left to Kotlin until there is a new one.
     */
    var cut: Step? = null
        private set
    private var cutRoute: Route? = null

    /**
     * Presses the [keys] for this tick of [route], from its step [from] on; null to leave the tick to Kotlin.
     */
    fun tick(keys: MovementKeys, frameYRot: Float, route: Route, from: Int): NativeStatus? {
        val wasWalking = isWalking
        isWalking = false
        val isOurs = route !== cutRoute && canWalk() && (wasWalking || !route.placesSoon(from))
        val blocks = if (isOurs) blocks() else null
        if (blocks == null) return null
        return try {
            walk(blocks, route, from, wasWalking).also { status ->
                if (status == NativeStatus.MOVING || status == NativeStatus.ARRIVED) press(keys, frameYRot, route)
            }
        } catch (e: NativeException) {
            context.logger.warn("The native library stopped walking", e)
            rest()
            null
        }
    }

    private fun canWalk(): Boolean {
        if (restTicks > 0) {
            restTicks--
            return false
        }
        val options = context.options()
        val holdsKeys = options.minPressTicks > 0 || options.minReleaseTicks > 0
        return NativeLibrary.isAvailable && !holdsKeys && !body.player.isUsingItem &&
            body.simulationHooks === SimulationHooks.VANILLA
    }

    /**
     * Whether a step soon after the one at [from] belongs to a bridge or a pillar.
     */
    private fun Route.placesSoon(from: Int): Boolean =
        (from..minOf(from + 2, steps.lastIndex)).any { steps[it].places.isNotEmpty() }

    private fun blocks(): LiveBlocks? = (body.level as? NativeLevel)?.liveBlocks.takeIf { body.player is NativeMover }

    private fun walk(blocks: LiveBlocks, route: Route, from: Int, wasWalking: Boolean): NativeStatus? {
        val player = body.player as NativeMover
        ticks++
        val terrain = blocks.terrainAt(body.player.blockPosition(), route.abilities.canSprint) ?: return null
        if (!refresh(blocks, route, from, isNew = !wasWalking || follower?.route !== route)) return null
        val last = follower?.takeIf { it.route === route }
        val follower = last ?: NativeFollower(route, blocks.breakTicks(route, body.level), terrain)
        this.follower = follower
        if (last == null || !wasWalking || index != from) follower.skipTo(from)
        player.copyTo(moved.player)
        if (!wasWalking || moved.surprises > 0 || ticks % 20 == 0) player.nativeTraits().write(moved.traits)
        val pace = (body.turning ?: Turning.linear(Turning.CALM_TURN)).walkingPace()
        val reach = body.player.blockInteractionRange()
        moved.setView(body.movementYRot, body.sentRotation.xRot, pace, body.viewStep, context.gaze.yRot, reach)
        val status = follower.tick(terrain, moved, hands)
        when (status) {
            NativeStatus.ARRIVED -> index = route.steps.size
            NativeStatus.CUT -> {
                cut = route.steps[moved.index]
                cutRoute = route
            }
            else -> index = moved.index
        }
        if (moved.surprises >= MAX_SURPRISES) rest()
        return status
    }

    /**
     * Compares the blocks of each of the next steps of [route] with the game before the library gets there, and now and
     * then those of the next one; false while one has to be copied again.
     *
     * @agent claude-opus-5-6
     */
    private fun refresh(blocks: LiveBlocks, route: Route, from: Int, isNew: Boolean): Boolean {
        val end = minOf(from + STEPS_AHEAD, route.steps.size)
        if (isNew) {
            later = from
            while (later < end) if (!blocks.refresh(route.steps[later++])) return false
            return true
        }
        later = maxOf(later, from)
        when {
            later < end -> if (blocks.refresh(route.steps[later])) later++
            ticks % 4 == 0 -> blocks.refresh(route.steps[minOf(from + 1, route.steps.lastIndex)])
        }
        if (moved.surprises == 1) blocks.refreshAround(body.player.blockPosition())
        return true
    }

    private fun press(keys: MovementKeys, frameYRot: Float, route: Route) {
        isWalking = true
        moved.press(keys, frameYRot)
        val step = route.steps.getOrNull(index)
        val staysLevel = route.steps.getOrNull(index + 1)?.let { it.edge || it.isLevelWalk } != false
        movement = Movement(
            target = step?.feet,
            sprint = moved.isSprinting,
            dive = step?.isUnderWater == true,
            isPlainWalk = step?.isLevelWalk == true && !moved.isFlying,
            look = moved.look.takeIf { !moved.isWorking },
            safeWalk = staysLevel && step?.edge == true,
        )
    }

    /**
     * Something else moves the player: Kotlin walks for a while, as it corrects what happened instead of foreseeing it,
     * and longer each time.
     */
    private fun rest() {
        restTicks = REST_TICKS shl rests
        rests = minOf(rests + 1, 5)
        follower = null
    }

    fun clear() {
        isWalking = false
        follower = null
        cutRoute = null
        movement = Movement.NONE
    }

    private companion object {
        const val MAX_SURPRISES = 3
        const val STEPS_AHEAD = 12
        const val REST_TICKS = 100
    }
}
