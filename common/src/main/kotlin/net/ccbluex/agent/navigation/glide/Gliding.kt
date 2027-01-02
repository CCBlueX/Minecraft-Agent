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

package net.ccbluex.agent.navigation.glide

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.natives.createGlideSearch
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.TargetProgress
import net.ccbluex.agent.pathfinder.glide.Cruise
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.glide.Landing
import net.ccbluex.agent.pathfinder.glide.Rockets
import net.ccbluex.agent.pathfinder.glide.Route
import net.ccbluex.agent.pathfinder.glide.RouteSearch
import net.ccbluex.agent.pathfinder.glide.Steering
import net.ccbluex.agent.pathfinder.route.BackgroundSearch
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items

/**
 * Glides to goals for a walking navigator while an elytra is worn: plans a glide to goals far enough away and below,
 * or within reach of rockets, and flies it from take-off to touch-down. Farther goals are cruised to with rockets. In
 * the air, falls and glides are taken over and steered through open space, see [LivePassage].
 *
 * From LiquidBounce: [Gliding.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/glide/Gliding.kt#L57-L293)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Gliding(private val context: NavigationContext) {

    private val search = BackgroundSearch<Route>({ context.body.level }, executor = context.executor)
    private val airways = Airways(context)
    private val contacts = Contacts(context)
    private var glide: Glide? = null
    private var ticks = 0
    private var retryAt = 0
    private var shouldFireRocket = false
    private var holdsRocketSlot = false

    val isActive: Boolean
        get() = glide != null

    var sprint = false
        private set

    private val player
        get() = context.body.player

    private val level
        get() = context.body.level

    /**
     * Glides one tick towards [goal]; false to walk instead. Glides from the ground are planned there unless
     * [direct]; in the air, a fall or a glide is taken over and follows the goal wherever it moves.
     */
    fun navigate(goal: Vec3, radius: Double, abilities: GlideAbilities?, direct: Boolean, frameYRot: Float): Boolean {
        ticks++
        releaseRocketSlot()
        contacts.tick()
        val glide = retarget(goal, abilities) ?: start(goal, radius, abilities, direct) ?: return false
        if (!fly(glide, frameYRot)) {
            return false
        }
        (glide.steering as? LivePassage)?.let { passage ->
            passage.landsAtTarget = context.hasGlideGround(goal)
            airways.tick(passage, goal, radius)
        }
        steer(glide)
        useRocket()
        return true
    }

    /**
     * Stops planning and steering; a glide in the air goes on as the game moves it.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun halt() {
        search.cancel()
        airways.reset()
        contacts.reset()
        glide = null
        shouldFireRocket = false
        sprint = false
        releaseRocketSlot()
    }

    fun blockChanged(pos: BlockPos) {
        search.blockChanged(pos)
        airways.blockChanged(pos)
        (glide?.steering as? LivePassage)?.blockChanged(pos)
    }

    fun levelChanged() {
        search.levelChanged()
        airways.levelChanged()
    }

    /**
     * The glide flown, turned towards [goal] once that moved while in the air.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun retarget(goal: Vec3, abilities: GlideAbilities?): Glide? {
        val glide = glide ?: return null
        if (abilities == null || player.onGround() || glide.goal.distanceToSqr(goal) <= GOAL_MOVED * GOAL_MOVED) {
            return glide
        }
        return passage(goal, abilities, glide.hasOpened, glide.rockets)
    }

    private fun start(goal: Vec3, radius: Double, abilities: GlideAbilities?, direct: Boolean): Glide? {
        if (abilities == null) {
            search.cancel()
            return null
        }
        if (!player.onGround() && ticks >= retryAt && (player.isFallFlying || context.isFallingFarForGlide())) {
            return passage(goal, abilities, player.isFallFlying)
        }
        if (player.isFallFlying) {
            return null
        }

        glide = cruise(goal, abilities, direct) ?: planned(goal, abilities)
        if (glide == null) {
            planIfUseful(goal, radius, abilities, direct)
        }
        return glide
    }

    /**
     * A rocket cruise to a [goal] too far for one glide or not loaded, under an open sky, if the rockets reach.
     */
    private fun cruise(goal: Vec3, abilities: GlideAbilities, direct: Boolean): Glide? {
        if (direct || ticks < retryAt || !player.onGround() || level.hasCeiling()) {
            return null
        }

        val start = player.position()
        val distance = start.horizontalDistanceTo(goal)
        val loaded = level.hasChunkAt(BlockPos.containing(goal))
        if (distance < MIN_DISTANCE || distance <= MAX_DISTANCE && loaded) {
            return null
        }

        val climb = Cruise.cruiseAltitude(start, goal, liveHeights) - start.y
        if (abilities.rockets < Cruise.rocketsNeeded(distance, climb, abilities.rocketTicks)) {
            return null
        }

        search.cancel()
        val rockets = Rockets(abilities.rockets, abilities.rocketTicks)
        val cruise = Cruise(goal, liveHeights, rockets, level.maxY) { context.groundNearGlide(it, liveHeights) }
        return Glide(goal, cruise, rockets)
    }

    private fun planned(goal: Vec3, abilities: GlideAbilities): Glide? = when (val result = search.poll()) {
        Outcome.Searching -> null

        is Outcome.Found -> {
            search.cancel()
            val path = result.value
            val standsAtStart = player.onGround() &&
                path.start.distanceToSqr(player.position()) < START_TOLERANCE * START_TOLERANCE
            if (standsAtStart) {
                val rockets = Rockets(path.rockets, abilities.rocketTicks)
                Glide(goal, Landing(goal, rockets, path.approach), rockets, path)
            } else {
                null
            }
        }

        Outcome.AlreadyThere, is Outcome.Failed -> {
            search.cancel()
            retryAt = ticks + RETRY_TICKS
            null
        }
    }

    private fun planIfUseful(goal: Vec3, radius: Double, abilities: GlideAbilities, direct: Boolean) {
        if (!search.isIdle || ticks < retryAt || direct || !player.onGround()) {
            return
        }

        val start = player.position()
        val distance = start.horizontalDistanceTo(goal)
        val drop = start.y - goal.y
        if (distance < MIN_DISTANCE || distance > MAX_DISTANCE || drop < MIN_DROP && abilities.rockets == 0) {
            return
        }

        search.request(BlockPos.containing(start) to goal, RouteSearch.region(start, goal)) { terrain ->
            createGlideSearch(terrain, start, goal, radius, abilities)
                ?: RouteSearch(terrain, start, goal, radius, abilities)
        }
    }

    /**
     * Jumps and opens the elytra in the air, then leaves the steering to [steer] until touch-down.
     */
    private fun fly(glide: Glide, frameYRot: Float): Boolean {
        glide.ticks++
        if (player.isFallFlying && !player.onGround()) {
            glide.hasOpened = true
        } else if (glide.hasOpened && player.onGround() || !glide.hasOpened && glide.ticks > TAKE_OFF_TICKS) {
            if (!glide.hasOpened) {
                retryAt = ticks + RETRY_TICKS
            }
            halt()
            return false
        }

        val jump = when {
            player.isFallFlying -> false
            player.onGround() -> true
            else -> pressToOpen(glide)
        }
        glide.jumped = jump
        val direction = if (glide.hasOpened) {
            Input.EMPTY
        } else {
            getDirectionalInputTowards(glide.goal.subtract(player.position()), frameYRot)
        }
        context.body.press(direction.copy(jump = jump, sneak = false, sprint = false), true)
        sprint = !glide.hasOpened

        context.route.blocks(emptyList(), emptyList())
        context.route.following(glide.points(player.position()), progress)
        return true
    }

    /**
     * A fresh jump press in the air opens the elytra. The server may first answer with it closed, and a second press
     * before that answer would close it, so the next press waits.
     */
    private fun pressToOpen(glide: Glide): Boolean {
        if (glide.jumped || glide.ticks - glide.pressedAt < REOPEN_TICKS) {
            return false
        }

        glide.pressedAt = glide.ticks
        return true
    }

    private fun steer(glide: Glide) {
        if (player.isFallFlying) {
            val input = glide.steering.steer(player.position(), player.deltaMovement, player.motionTraits())
            shouldFireRocket = input.shouldFireRocket
            context.body.look(ViewRotation(input.yRot, input.xRot), LookPurpose.STEER)
        } else {
            context.body.look(ViewRotation(glide.goal.subtract(player.position()).yRot, 0f), LookPurpose.MOVEMENT)
        }
    }

    /**
     * Fires once this tick's rotation is set, which the server expects the rocket to be used with.
     */
    private fun useRocket() {
        if (!shouldFireRocket) {
            return
        }
        shouldFireRocket = false

        if (player.offhandItem.`is`(Items.FIREWORK_ROCKET)) {
            context.body.useItem(InteractionHand.OFF_HAND)
            return
        }
        val inventory = player.inventory
        val slot = (0 until Inventory.SELECTION_SIZE).firstOrNull {
            inventory.getItem(it).`is`(Items.FIREWORK_ROCKET)
        } ?: return
        context.body.selectHotbarSlot(slot)
        holdsRocketSlot = true
        context.body.useItem(InteractionHand.MAIN_HAND)
    }

    private fun releaseRocketSlot() {
        if (holdsRocketSlot) {
            holdsRocketSlot = false
            context.body.releaseHotbarSlot()
        }
    }

    private val liveHeights = context.liveGlideHeights()

    /**
     * A glide in the air along routes through open space to [goal], once the elytra is open.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun passage(
        goal: Vec3,
        abilities: GlideAbilities,
        hasOpened: Boolean,
        existing: Rockets? = null,
    ): Glide {
        search.cancel()
        airways.reset()
        val rockets = existing?.takeIf { it.boostTicks > 0 } ?: Rockets(abilities.rockets, abilities.rocketTicks)
        val clearance = context.options().glideRoom
        val steering = LivePassage(goal, rockets, clearance, context.hasGlideGround(goal)) { level }
        return Glide(goal, steering, rockets).also {
            it.hasOpened = hasOpened
            glide = it
        }
    }

    private val progress = TargetProgress(context.body, { isActive }) { glide?.landing }

    /**
     * A glide from take-off to touch-down: planned along [path], or a cruise without one.
     */
    private class Glide(
        val goal: Vec3,
        val steering: Steering,
        val rockets: Rockets,
        private val path: Route? = null,
    ) {
        var ticks = 0
        var hasOpened = false
        var pressedAt = -REOPEN_TICKS

        /**
         * Whether jump was pressed last tick.
         */
        var jumped = false

        fun points(position: Vec3): List<Vec3> =
            path?.points ?: (steering as? LivePassage)?.route?.takeIf { it.size > 1 }
                ?: listOf(position, steering.target)

        val landing: Vec3
            get() = path?.landing ?: steering.target
    }

    private companion object {
        const val MIN_DISTANCE = 16.0
        const val MAX_DISTANCE = 192.0
        const val MIN_DROP = 6.0
        const val START_TOLERANCE = 1.0
        const val RETRY_TICKS = 40
        const val TAKE_OFF_TICKS = 24
        const val REOPEN_TICKS = 10
        const val GOAL_MOVED = 1.5
    }

}
