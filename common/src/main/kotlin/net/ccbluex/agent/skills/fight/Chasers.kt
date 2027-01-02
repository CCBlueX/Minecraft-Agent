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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion.Companion.INPUT_FRICTION
import net.ccbluex.agent.simulation.PlayerMotion.Companion.SPRINT_AIR_SPEED
import net.ccbluex.agent.simulation.SPRINT_FACTOR
import net.ccbluex.agent.simulation.frictionInfluencedSpeed
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_HORIZONTAL_AIR_DRAG
import net.ccbluex.agent.world.entity.Player

/**
 * Two or more [opponents] running at the fighter, moved on tick by tick to see what a move costs in hits.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Chasers(
    private val fight: BuiltInFight,
    private val opponents: List<LivingEntity>,
    private val hasGround: (Vec3) -> Boolean = { EdgeGuard.hasFloor(fight.body.level, it, EdgeGuard.VOID_DEPTH) },
    private val isWall: (Vec3) -> Boolean = { EdgeGuard.isWallAt(fight.body.level, it) },
) {

    private val player get() = fight.player

    /**
     * From 0 with an edge close by, where backing off ends in the void, to 1 in the open.
     */
    private val room: Double by lazy {
        if (!fight.rules.guardsEdges) return@lazy 1.0
        val free = EdgeGuard.DIRECTIONS.map { distanceToVoid(player.position(), it, 12.0) }
        ((free.average() - 7.0) / 4.0).coerceIn(0.0, 1.0)
    }

    /**
     * The hits to expect in the next ten ticks of moving [way], sooner ones and those towards an edge counting more.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun danger(way: Vec3, isSprinting: Boolean): Double {
        if (opponents.size < 2 || room == 0.0) return 0.0
        val chasers = opponents.map(::Chaser)
        val isAirborne = !player.onGround()
        val speed = MotionTraits.capture(player).walkingSpeed * if (isSprinting) SPRINT_FACTOR else 1f
        val friction = player.frictionBelow()
        var position = player.position()
        var movement = player.deltaMovement.horizontal()
        var unhurt = 1.0
        var danger = 0.0
        for (tick in 1..10) {
            movement = travel(movement, way, speed, friction, isAirborne)
            position = position.add(movement)
            val hits = chasers.mapNotNull { it.chase(position) }
            if (tick <= player.hurtTime || hits.isEmpty()) continue
            val missed = hits.fold(1.0) { missed, hit -> missed * (1.0 - hit.chance) }
            danger += unhurt * (1.0 - missed) * hits.maxOf { cost(position, it.way) } * (1.0 - 0.05 * tick)
            unhurt *= missed
        }
        return room * danger
    }

    private fun cost(position: Vec3, way: Vec3): Double {
        val hit = if (fight.rules.ringCentre != null) 0.2 else 1.0
        if (!fight.rules.guardsEdges) return hit
        return hit + 0.5 * (Moves.KNOCKBACK - distanceToVoid(position, way, Moves.KNOCKBACK))
    }

    private fun distanceToVoid(position: Vec3, way: Vec3, limit: Double) =
        EdgeGuard.voidEdgeDistance(
            here = position,
            direction = way,
            maxDistance = limit,
            hasGround = hasGround,
            isWall = isWall,
        )

    private class Hit(val chance: Double, val way: Vec3)

    /**
     * @agent claude-opus-5-6
     */
    private class Chaser(opponent: LivingEntity) {
        private var position = opponent.position()
        private var movement = opponent.deltaMovement.horizontal()
        private var hurtTime = opponent.hurtTime
        private val speed = opponent.chaseSpeed()
        private val friction = opponent.frictionBelow()
        private val reach = (opponent as? Player)?.entityInteractionRange() ?: 3.0

        /**
         * Runs a tick towards [target]; the hit it may land from there, null out of reach.
         */
        fun chase(target: Vec3): Hit? {
            val away = target.subtract(position).horizontal()
            val distance = away.length()
            val way = if (distance < 1e-6) Vec3.ZERO else away.scale(1 / distance)
            movement = travel(movement, way, speed, friction, isAirborne = hurtTime > 4)
            if (hurtTime > 0) hurtTime--
            if (distance > 0.9) position = position.add(movement)
            val chance = 0.25 * ((reach + 0.1 - distance) / 0.4).coerceAtMost(1.0)
            return if (chance > 0) Hit(chance, way) else null
        }
    }
}

/**
 * The [movement] after a tick of running [way] at [speed], as the game moves a player or mob.
 *
 * @agent claude-opus-5-6
 */
private fun travel(movement: Vec3, way: Vec3, speed: Float, friction: Float, isAirborne: Boolean): Vec3 {
    val push = if (isAirborne) SPRINT_AIR_SPEED else frictionInfluencedSpeed(speed, friction)
    val drag = if (isAirborne) BASE_HORIZONTAL_AIR_DRAG else friction * BASE_HORIZONTAL_AIR_DRAG
    return movement.scale(drag.toDouble()).add(way.scale((push * INPUT_FRICTION).toDouble()))
}

/**
 * The speed a sprinting player or a mob runs with; a mob's input is its speed again, as Mob.setSpeed sets it.
 *
 * @agent claude-opus-5-6
 */
private fun LivingEntity.chaseSpeed(): Float {
    if (this is Player) return MotionTraits.capture(this).walkingSpeed * SPRINT_FACTOR
    val speed = getAttributeValue(Attributes.MOVEMENT_SPEED).toFloat()
    return speed * speed
}

/** @agent claude-opus-5-6 */
private fun LivingEntity.frictionBelow(): Float {
    val below = (this as? Player)?.blockPosBelowThatAffectsMyMovement ?: blockPosition().below()
    return level().getBlockState(below).block.friction
}
