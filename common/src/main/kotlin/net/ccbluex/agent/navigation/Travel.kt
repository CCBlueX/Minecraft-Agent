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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.flight.Flying
import net.ccbluex.agent.navigation.flight.captureFlight
import net.ccbluex.agent.navigation.glide.Gliding
import net.ccbluex.agent.navigation.glide.RoofBounce
import net.ccbluex.agent.navigation.glide.captureGlide
import net.ccbluex.agent.navigation.ride.Riding
import net.ccbluex.agent.navigation.run.Running
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.radius

/**
 * The ways of a [Navigator] besides walking: riding a vehicle, flying, gliding, bouncing along a roof and
 * running. Taking one up stops the walk through [stopWalking]; a ride only [resetWalk]s, as it shows its own route.
 *
 * From LiquidBounce: [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L330-L387)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Travel(
    private val context: NavigationContext,
    private val stopWalking: () -> Unit,
    private val resetWalk: () -> Unit,
) {

    private val flight = Flying(context)
    private val glide = Gliding(context)
    private val bounce = RoofBounce(context)
    private val ride = Riding(context) { context.options().maxLength }
    val run = Running(context)

    /**
     * Where the way taken this tick steers to, null where it turns the player itself.
     */
    var target: Vec3? = null
        private set

    /**
     * Whether the way taken this tick sprints.
     */
    var sprint = false
        private set

    /**
     * Whether the player is on a run worked out to the tick, which nothing may slow down.
     */
    val isRunning: Boolean
        get() = run.isMoving

    /**
     * Drives a ridden vehicle one tick towards [goal]; false without one.
     */
    fun ride(goal: Vec3, radius: Double): Boolean {
        if (!ride.navigate(goal, radius)) {
            return false
        }

        haltFlying()
        haltRun()
        resetWalk()
        return true
    }

    /**
     * Flies, glides, bounces or runs one tick towards [goal]; false to walk. [straight] tells a straight walk gets
     * there. A run goes on first, as its hops over a gap look like falls to glide from.
     */
    fun fly(destination: Destination, goal: Vec3, straight: Boolean): Boolean {
        if (run.isMoving && run(destination, goal, straight)) {
            return true
        }

        val flies = fly(goal, destination.radius, straight, context.body.inputYRot) ||
            (bounce.isActive && bounce(goal, context.body.inputYRot)) ||
            glide(goal, destination.radius, straight, context.body.inputYRot) ||
            bounce(goal, context.body.inputYRot)
        if (flies) {
            haltRun()
        }
        return flies || run(destination, goal, straight)
    }

    private fun fly(goal: Vec3, radius: Double, straight: Boolean, frameYRot: Float): Boolean {
        val abilities = context.captureFlight(flight.handling)?.takeUnless { straight && !it.isFlying }
        if (abilities == null) {
            flight.halt()
            return false
        }

        if (!flight.isActive) {
            glide.halt()
            bounce.halt()
            stopWalking()
        }

        flight.navigate(goal, radius, context.options().maxLength, abilities, frameYRot)
        target = flight.target
        sprint = flight.sprint
        return true
    }

    private fun glide(goal: Vec3, radius: Double, straight: Boolean, frameYRot: Float): Boolean {
        val wasGliding = glide.isActive
        return glide.navigate(goal, radius, context.captureGlide(), straight, frameYRot) &&
            take(wasGliding, glide.sprint)
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun bounce(goal: Vec3, frameYRot: Float): Boolean {
        val wasBouncing = bounce.isActive
        if (!bounce.navigate(goal, context.captureGlide(), frameYRot)) {
            return false
        }

        if (!wasBouncing) {
            glide.halt()
        }
        return take(wasBouncing, sprint = true)
    }

    private fun run(destination: Destination, goal: Vec3, straight: Boolean): Boolean {
        val wasRunning = run.isActive
        return run.navigate(destination, goal, straight) && take(wasRunning, sprint = true)
    }

    /**
     * Goes a way that turns the player itself, instead of walking.
     */
    private fun take(wasTaken: Boolean, sprint: Boolean): Boolean {
        if (!wasTaken) {
            stopWalking()
        }
        target = null
        this.sprint = sprint
        return true
    }

    fun halt() {
        ride.halt()
        haltFlying()
        haltRun()
    }

    fun haltRun() {
        run.halt()
    }

    fun haltFlying() {
        flight.halt()
        glide.halt()
        bounce.halt()
    }

    fun blockChanged(pos: BlockPos) {
        flight.blockChanged(pos)
        glide.blockChanged(pos)
        ride.blockChanged(pos)
        run.blockChanged(pos)
    }

    fun levelChanged() {
        flight.levelChanged()
        glide.levelChanged()
        ride.levelChanged()
        run.levelChanged()
    }
}
