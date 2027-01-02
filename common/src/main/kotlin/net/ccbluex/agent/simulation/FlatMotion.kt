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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.PlayerMotion.Companion.AIR_SPEED
import net.ccbluex.agent.simulation.PlayerMotion.Companion.INPUT_FRICTION
import net.ccbluex.agent.simulation.PlayerMotion.Companion.SPRINT_AIR_SPEED
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_HORIZONTAL_AIR_DRAG
import net.ccbluex.agent.world.entity.Player

/**
 * Where running takes an [entity] tick by tick, as LivingEntity.travel moves it over open ground.
 *
 * @agent claude-opus-5-6
 */
internal class FlatMotion(entity: LivingEntity, isSprinting: Boolean) {

    private var deltaMovement = entity.deltaMovement.horizontal()
    private val blockFriction = entity.level().getBlockState(
        (entity as? Player)?.blockPosBelowThatAffectsMyMovement ?: entity.blockPosition().below(),
    ).block.friction
    private val groundPush: Float
    private val airPush: Float

    init {
        val speed = when (entity) {
            is Player -> MotionTraits.capture(entity).walkingSpeed * if (isSprinting) SPRINT_FACTOR else 1f
            else -> entity.getAttributeValue(Attributes.MOVEMENT_SPEED).toFloat()
        }
        val input = if (entity is Player) INPUT_FRICTION else speed * INPUT_FRICTION
        groundPush = frictionInfluencedSpeed(speed, blockFriction) * input
        airPush = (if (entity is Player && isSprinting) SPRINT_AIR_SPEED else AIR_SPEED) * input
    }

    /**
     * The step of a tick of running [way].
     */
    fun tick(way: Vec3, isAirborne: Boolean): Vec3 {
        val friction = if (isAirborne) BASE_HORIZONTAL_AIR_DRAG else blockFriction * BASE_HORIZONTAL_AIR_DRAG
        val push = if (isAirborne) airPush else groundPush
        deltaMovement = deltaMovement.scale(friction.toDouble()).add(way.scale(push.toDouble()))
        return deltaMovement
    }
}
