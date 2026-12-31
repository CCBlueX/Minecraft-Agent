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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.abs
import kotlin.math.hypot

/**
 * How a player moves now, in blocks a tick, read from the last positions the server sent.
 *
 * From LiquidBounce: [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L27-L221)
 */
internal class Velocity(
    val x: Double,
    val y: Double,
    val z: Double,

    /**
     * Ticks the player has moved on since its last position.
     */
    val age: Double = 0.0,

    /**
     * The speed now against the speed before.
     */
    val acceleration: Double = 1.0,

    /**
     * Ticks without a new position.
     */
    val staleTicks: Int = 0,
) {
    val horizontal: Double get() = hypot(x, z)

    companion object {
        private const val DRAG = LivingEntity.BASE_VERTICAL_AIR_DRAG.toDouble()
        private const val GRAVITY = LivingEntity.DEFAULT_BASE_GRAVITY

        /**
         * The velocity of a player whose position last changed in [changes], [now] being its last sample.
         */
        fun of(changes: List<Sample>, now: Sample): Velocity {
            val staleTicks = now.tick - changes.last().tick
            if (changes.size < 2 || staleTicks >= 4) {
                return Velocity(0.0, 0.0, 0.0, staleTicks = staleTicks)
            }
            val latest = changes[changes.lastIndex]
            val before = changes[changes.lastIndex - 1]
            val ticks = maxOf(1, latest.tick - before.tick)
            if (ticks > 6) {
                return Velocity(0.0, 0.0, 0.0, staleTicks = staleTicks)
            }
            val vx = (latest.pos.x - before.pos.x) / ticks
            val vz = (latest.pos.z - before.pos.z) / ticks
            val (previousX, previousZ) = previous(changes, vx, vz)
            val speed = hypot(vx, vz)
            val previousSpeed = hypot(previousX, previousZ)
            val isSteady = speed > 0.03 && previousSpeed > 0.03 &&
                (vx * previousX + vz * previousZ) / (speed * previousSpeed) > 0.90
            val kept = when (staleTicks) {
                0, 1 -> 1.0
                2 -> 0.55
                else -> 0.18
            }
            return Velocity(
                x = (if (isSteady) 0.72 * vx + 0.28 * previousX else vx) * kept,
                y = vertical(changes, now.onGround),
                z = (if (isSteady) 0.72 * vz + 0.28 * previousZ else vz) * kept,
                age = when (staleTicks) {
                    0 -> 0.0
                    1, 2 -> 1.0
                    else -> 0.5
                },
                acceleration = if (previousSpeed > 0.04) speed / previousSpeed else 1.0,
                staleTicks = staleTicks,
            )
        }

        private fun previous(changes: List<Sample>, vx: Double, vz: Double): Pair<Double, Double> {
            if (changes.size < 3) {
                return vx to vz
            }
            val latest = changes[changes.lastIndex - 1]
            val before = changes[changes.lastIndex - 2]
            val ticks = maxOf(1, latest.tick - before.tick)
            if (ticks > 4) {
                return vx to vz
            }
            return (latest.pos.x - before.pos.x) / ticks to (latest.pos.z - before.pos.z) / ticks
        }

        /**
         * The vertical velocity the game's own jump and fall leave after the last change in height, which may have
         * come over several ticks at once.
         */
        private fun vertical(changes: List<Sample>, onGround: Boolean): Double {
            val latest = changes[changes.lastIndex]
            val before = changes[changes.lastIndex - 1]
            val ticks = maxOf(1, latest.tick - before.tick)
            val rise = latest.pos.y - before.pos.y
            if (onGround && abs(rise) < 0.04) {
                return 0.0
            }
            val riseBefore = if (changes.size >= 3) before.pos.y - changes[changes.lastIndex - 2].pos.y else 0.0
            return if (riseBefore <= 0.04 && rise > 0.22) afterJump(rise, ticks) else afterFall(rise, ticks)
        }

        private fun afterJump(rise: Double, ticks: Int): Double {
            val jump = LivingEntity.BASE_JUMP_POWER.toDouble()
            val afterOne = fall(jump)
            val afterTwo = fall(afterOne)
            return when (ticks) {
                1 -> fall(rise)
                2 -> if (abs(rise - jump) < abs(rise - (jump + afterOne))) afterOne else afterTwo
                3 -> when {
                    rise < 0.58 -> afterOne
                    rise < 0.88 -> afterTwo
                    else -> fall(afterTwo)
                }
                else -> rise / ticks
            }
        }

        private fun afterFall(rise: Double, ticks: Int): Double = when (ticks) {
            1 -> fall(rise)
            2 -> fall(fall((rise + GRAVITY * DRAG) / (1.0 + DRAG)))
            3 -> {
                val first = (rise + GRAVITY * (DRAG + DRAG + DRAG * DRAG)) / (1.0 + DRAG + DRAG * DRAG)
                fall(fall(fall(first)))
            }
            else -> rise / ticks
        }

        /**
         * The vertical velocity a tick after [velocity] in the air.
         */
        fun fall(velocity: Double): Double = (velocity - GRAVITY) * DRAG
    }
}
