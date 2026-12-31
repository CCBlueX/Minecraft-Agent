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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.fma
import net.ccbluex.agent.math.right
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.EntityHitResult
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Entity
import kotlin.math.pow

/**
 * An arrow flying from [pos] at [deltaMovement] as AbstractArrow moves it, until it hits a block of [blocks] or one of
 * [entities], when given. The level stays untouched.
 *
 * From LiquidBounce: [SimulatedArrow.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/SimulatedArrow.kt#L33-L128)
 *
 * @agent claude-opus-5-5
 */
public class SimulatedArrow(
    private val blocks: BlockGetter,
    private val entities: Level?,
    pos: Vec3,
    deltaMovement: Vec3,
) {

    /**
     * An arrow in [level], hitting its entities only with [collideEntities].
     */
    @JvmOverloads
    public constructor(level: Level, pos: Vec3, deltaMovement: Vec3, collideEntities: Boolean = true) :
        this(level, level.takeIf { collideEntities }, pos, deltaMovement)

    public var pos: Vec3 = pos
        private set

    public var deltaMovement: Vec3 = deltaMovement
        private set

    /**
     * It hit something and stays where it hit.
     */
    public var isInGround: Boolean = false
        private set

    /**
     * Flies one tick; what it hit in that tick, else null.
     */
    public fun tick(): HitResult? {
        if (isInGround) {
            return null
        }

        val next = pos.add(deltaMovement)
        deltaMovement = slow(deltaMovement)

        val hit = hitBetween(pos, next)
        if (hit != null) {
            pos = hit.location
            isInGround = true
            return hit
        }

        pos = next
        return null
    }

    private fun hitBetween(from: Vec3, to: Vec3): HitResult? {
        val block = blocks.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, null))
            .takeIf { it.type != HitResult.Type.MISS }
        return entities?.let { entityHit(it, from, block?.location ?: to) } ?: block
    }

    /**
     * ProjectileUtil.getEntityHitResult for an arrow in its first tick: the nearest box crossed, without margin.
     */
    private fun entityHit(entities: Level, from: Vec3, to: Vec3): EntityHitResult? {
        val area = AABB(from, from).inflate(SEARCH_SIZE).expandTowards(to.subtract(from)).inflate(1.0)
        var nearest = Double.MAX_VALUE
        var hit: EntityHitResult? = null
        for (entity in entities.getEntities(null, area, ::canHit)) {
            val at = entity.boundingBox.clip(from, to) ?: continue
            val distance = from.distanceToSqr(at)
            if (distance < nearest) {
                nearest = distance
                hit = EntityHitResult(entity, at)
            }
        }
        return hit
    }

    private fun canHit(entity: Entity): Boolean = !entity.isSpectator && entity.isAlive && entity.isPickable

    /**
     * Where an arrow that hits nothing gets to, without flying it tick by tick. The ticks may end within one.
     *
     * From LiquidBounce: [AutoBowArrowSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowSolver.kt#L211-L262), [AutoBowAiBallistics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallistics.kt#L103-L112)
     */
    internal companion object {
        private const val DRAG = 0.99
        private const val GRAVITY = 0.05000000074505806
        private const val SEARCH_SIZE = 0.45

        /**
         * How fast an arrow leaves a bow that was drawn for [ticks], null when that is too short to shoot.
         */
        fun speedAfterDraw(ticks: Int): Double? {
            val drawn = ticks / 20.0f
            val power = minOf((drawn * drawn + drawn * 2.0f) / 3.0f, 1.0f)
            return if (power < 0.1f) null else power * 3.0
        }

        /**
         * Where an arrow starts that is shot from [eye] along [direction]: a little below, on 1.8 to the right as well.
         */
        fun startOf(eye: Vec3, direction: Vec3, mechanics: Mechanics): Vec3 {
            val below = eye.subtract(0.0, 0.1, 0.0)
            return if (mechanics == Mechanics.V1_8) below.fma(0.16, direction.right()) else below
        }

        /**
         * How much bigger than its box something is to an arrow after [ticks].
         */
        fun margin(ticks: Double, mechanics: Mechanics): Double =
            if (mechanics == Mechanics.V1_8) 0.3 else ((ticks - 2.0) / 20.0).coerceIn(0.0, 0.3)

        /**
         * What a tick leaves of the [velocity] of an arrow.
         */
        fun slow(velocity: Vec3): Vec3 = Vec3(velocity.x * DRAG, velocity.y * DRAG - GRAVITY, velocity.z * DRAG)

        /**
         * How far an arrow gets in [ticks] for each block a tick it starts with.
         */
        fun reach(ticks: Double): Double = (1.0 - DRAG.pow(ticks)) / (1.0 - DRAG)

        /**
         * How far gravity takes an arrow down in [ticks].
         */
        private fun drop(ticks: Double): Double = GRAVITY * (ticks - reach(ticks)) / (1.0 - DRAG)

        /**
         * How far from its start an arrow is that started with [velocity] and flew for [ticks].
         */
        fun offsetAfter(ticks: Double, velocity: Vec3): Vec3 {
            val reach = reach(ticks)
            return Vec3(velocity.x * reach, velocity.y * reach - drop(ticks), velocity.z * reach)
        }

        /**
         * How fast an arrow still flies after [ticks] that started with [velocity].
         */
        fun velocityAfter(ticks: Double, velocity: Vec3): Vec3 {
            val kept = DRAG.pow(ticks)
            return Vec3(velocity.x * kept, velocity.y * kept - GRAVITY * reach(ticks), velocity.z * kept)
        }

        /**
         * The velocity to start with that brings an arrow [offset] away in [ticks].
         */
        fun velocityFor(offset: Vec3, ticks: Double): Vec3 {
            val reach = reach(ticks)
            return Vec3(offset.x / reach, (offset.y + drop(ticks)) / reach, offset.z / reach)
        }
    }
}
