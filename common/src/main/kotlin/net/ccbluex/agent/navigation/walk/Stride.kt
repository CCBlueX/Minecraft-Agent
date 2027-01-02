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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.Player
import kotlin.math.abs

/**
 * How fast the player really walks on the ground against vanilla: the push the keys gave it a tick, the move it made
 * beyond the motion it carried, over the push vanilla gives at its movement speed. A speed feature of the host or an
 * effect that started after the route was searched shows in it, and the jumps and run-ups are timed with it.
 *
 * @agent claude-opus-5-5
 */
internal class Stride {

    /**
     * The measured push over vanilla's; 1 until measured.
     */
    var factor = 1.0
        private set

    /**
     * The move the player made in the last tick, zero when that tick was not measured.
     */
    var moved: Vec3 = Vec3.ZERO
        private set

    private var lastPosition: Vec3? = null
    private var carried = Vec3.ZERO
    private var wasOnGround = false

    /**
     * Crouching slows the move of the tick after, as [net.ccbluex.agent.simulation.PlayerMotion] has it.
     */
    private var wasCrouching = false

    /**
     * The movement speed at the last call. Sprinting may start or stop before or after the move of a tick, so a move
     * across a change was made at a speed not known.
     */
    private var lastSpeed = 0.0
    private var lastTick = 0

    /**
     * Measures the move [player] made since the last call, [pressedSprint] telling its sprint key; once a tick, before
     * its movement. A server sends the sprinting it knows of back late, which ends a sprint just begun: the player has
     * then sprinted between two calls that both see it walk, at a speed not known.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun tick(player: Player, pressedSprint: Boolean) {
        val position = player.position()
        val last = lastPosition
        val speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED)
        val isConsecutive = last != null && player.tickCount == lastTick + 1
        moved = if (isConsecutive) position.subtract(last) else Vec3.ZERO
        if (isConsecutive && player.isSprinting == pressedSprint && canMeasure(player, speed)) {
            val pushed = Mth.length(position.x - last.x - carried.x, position.z - last.z - carried.z)
            val vanilla = speed * INPUT_SCALE
            if (vanilla > 0.0 && pushed > vanilla * MIN_SHARE && pushed <= vanilla * MAX_FACTOR) {
                factor = (factor + (pushed / vanilla - factor) * WEIGHT).coerceIn(MIN_FACTOR, MAX_FACTOR)
            }
        }
        lastPosition = position
        carried = player.deltaMovement
        wasOnGround = player.onGround()
        wasCrouching = player.isCrouching
        lastSpeed = speed
        lastTick = player.tickCount
    }

    /**
     * Follows [player] without measuring its speed, for a tick that is not timed with it.
     *
     * @agent claude-opus-5-6
     */
    fun skip(player: Player) {
        val position = player.position()
        val last = lastPosition
        moved = if (last != null && player.tickCount == lastTick + 1) position.subtract(last) else Vec3.ZERO
        lastPosition = position
        lastTick = player.tickCount
        wasOnGround = false
    }

    /**
     * Drops the previous tick's sample so an intervening teleport is not measured, while keeping [factor].
     *
     * @agent gemini-4-neon
     */
    fun resetSample() {
        lastPosition = null
        carried = Vec3.ZERO
        moved = Vec3.ZERO
        wasOnGround = false
        wasCrouching = false
        lastSpeed = 0.0
    }

    /**
     * Resets both the previous sample and the measured [factor], as after a server setback.
     *
     * @agent gemini-4-neon
     */
    fun reset() {
        factor = 1.0
        resetSample()
    }

    private fun canMeasure(player: Player, speed: Double): Boolean =
        wasOnGround && !wasCrouching && speed == lastSpeed && walksPlainly(player)

    /**
     * [searched], the abilities a route was searched with, with [player] walking as fast as measured; [searched]
     * itself while that is within [SAME_PACE] of the walk it was searched for.
     *
     * @agent claude-opus-5-6
     */
    fun abilities(searched: WalkAbilities, player: Player): WalkAbilities {
        val motion = searched.motion
        val now = player.motionTraits().copy(canSprint = motion.canSprint, itemUse = null)
        val walkingSpeed = (now.walkingSpeed * factor).toFloat()
        val isAsFast = abs(walkingSpeed / motion.walkingSpeed - 1f) < SAME_PACE
        val (walking, sprinting) = motion
        if (isAsFast && now.copy(walkingSpeed = walking, sprintingSpeed = sprinting) == motion) return searched
        val sprintingSpeed = (now.sprintingSpeed * factor).toFloat()
        return searched.withMotion(now.copy(walkingSpeed = walkingSpeed, sprintingSpeed = sprintingSpeed))
    }

    /**
     * Whether the move just made was a plain walk on ground of normal friction, which vanilla pushes at the
     * movement speed.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun walksPlainly(player: Player): Boolean {
        if (!player.onGround() || player.horizontalCollision || player.isInWater || player.onClimbable() ||
            player.hurtTime > 0
        ) {
            return false
        }
        if (player.isCrouching || player.isUsingItem) {
            return false
        }
        val below = player.level().getBlockState(player.blockPosBelowThatAffectsMyMovement)
        return below.block.friction == PLAIN_FRICTION
    }

    private companion object {
        const val INPUT_SCALE = 0.98
        const val PLAIN_FRICTION = 0.6f

        /**
         * Share of vanilla's push below which the keys were mostly released.
         */
        const val MIN_SHARE = 0.25
        const val MIN_FACTOR = 0.25
        const val MAX_FACTOR = 4.0
        const val WEIGHT = 0.5

        /**
         * Share by which the measured walk may differ from the searched one and still count as the same.
         */
        const val SAME_PACE = 0.05f
    }
}
