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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_HORIZONTAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_JUMP_POWER
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import net.ccbluex.agent.world.entity.Player

/**
 * What sets how fast a player walks and how high it jumps; [walkingSpeed] is without sprinting. [mechanics] picks the
 * game version's movement formula.
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L537-L567)
 *
 * @agent claude-opus-5-5
 */
public class MotionTraits @JvmOverloads constructor(
    public val walkingSpeed: Float,
    public val jumpStrength: Float,
    public val jumpBoostPower: Float,
    public val mechanics: Mechanics = Mechanics.MODERN,
) {

    /**
     * [walkingSpeed] with the game's sprint modifier, which it multiplies as doubles.
     *
     * @agent claude-opus-5-6
     */
    internal val sprintingSpeed: Float = (walkingSpeed * SPRINT_FACTOR).toFloat()

    /**
     * How far a steady sprint over plain ground gets in a tick.
     *
     * @agent claude-opus-5-6
     */
    internal val sprintPace: Double = PlayerMotion.PLAIN_FRICTION.let {
        sprintPush(it) / (1.0 - it * BASE_HORIZONTAL_AIR_DRAG.toDouble())
    }

    /**
     * The upward motion of a jump from flat ground.
     */
    public val jumpPower: Double = (jumpStrength + jumpBoostPower).toDouble()

    /**
     * How high a jump from flat ground gets the feet.
     */
    public val jumpHeight: Double = rise(jumpPower)

    /**
     * LivingEntity.getFrictionInfluencedSpeed: what a tick of walking or sprinting on ground of [friction] pushes.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    internal fun groundSpeed(friction: Float, isSprinting: Boolean): Float {
        val speed = if (isSprinting) sprintingSpeed else walkingSpeed
        val isSlippery = friction > PlayerMotion.PLAIN_FRICTION
        return if (isSlippery) speed * (0.21600002f / (friction * friction * friction)) else speed
    }

    /**
     * What a tick of sprinting on ground of [friction] adds to the speed.
     *
     * @agent claude-opus-5-6
     */
    internal fun sprintPush(friction: Float): Double =
        groundSpeed(friction, isSprinting = true).toDouble() * PlayerMotion.INPUT_FRICTION

    public companion object {
        private const val SPRINT_FACTOR = 1.0 + 0.3f

        @JvmField
        public val DEFAULT: MotionTraits =
            MotionTraits(walkingSpeed = 0.1f, jumpStrength = BASE_JUMP_POWER, jumpBoostPower = 0f)

        /**
         * How high the feet get from moving up at [deltaY] until it is used up.
         */
        @JvmStatic
        public fun rise(deltaY: Double): Double {
            var motion = deltaY
            var height = 0.0
            while (motion > 0.0) {
                height += motion
                motion = (motion - DEFAULT_BASE_GRAVITY) * BASE_VERTICAL_AIR_DRAG
            }
            return height
        }

        /**
         * The traits of [player] now, effects included. Call on the game thread.
         *
         * @agent claude-opus-5-6
         */
        @JvmStatic
        public fun capture(player: Player): MotionTraits {
            val speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED)
            return MotionTraits(
                walkingSpeed = (if (player.isSprinting) speed / SPRINT_FACTOR else speed).toFloat(),
                jumpStrength = player.getAttributeValue(Attributes.JUMP_STRENGTH).toFloat(),
                jumpBoostPower = player.jumpBoostPower,
                mechanics = player.level().mechanics,
            )
        }
    }

}
