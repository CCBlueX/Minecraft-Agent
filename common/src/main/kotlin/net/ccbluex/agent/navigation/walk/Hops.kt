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
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.world.block.BlockKind
import kotlin.math.abs

/**
 * Sprint jumps along straight runs, which are faster than running.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L429-L460), [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L780-L839)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class Hops(private val context: NavigationContext, private val stride: Stride) {

    private val player get() = context.body.player

    /**
     * Where the sprint hop in the air was aimed; the steps it passes over lie behind the player.
     */
    var aim: Vec3? = null
        private set

    fun clear() {
        aim = null
    }

    /**
     * Whether to jump now towards [aim], which then stays the aim until landing.
     */
    fun starts(position: Vec3, aim: Vec3): Boolean {
        if (!canHop(position, aim)) {
            return false
        }
        this.aim = aim
        return true
    }

    /**
     * Whether to jump while sprinting straight on to [aim]. The jump pushes the way the player moves along, so it
     * waits until the player turned to the aim; the way is checked as far as the hop goes at the measured speed.
     * Under a two-block ceiling, a headhitter jump lands in a few ticks and accelerates past normal sprinting.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun canHop(position: Vec3, aim: Vec3): Boolean {
        val distance = position.horizontalDistanceTo(aim)
        val able = player.onGround() && player.isSprinting && player.foodData.foodLevel > HOP_FOOD
        if (!able) {
            return false
        }
        if (abs(Mth.wrapDegrees(aim.subtract(position).yRot - context.body.movementYRot)) > HOP_FACING) {
            return false
        }

        val terrain = Terrain.live(context.body.level)
        val headhitter = isHeadhitter(terrain, position)
        val minDistance = if (headhitter) HEADHITTER_DISTANCE else HOP_DISTANCE
        if (distance < minDistance) {
            return false
        }

        val dx = (aim.x - position.x) / distance
        val dz = (aim.z - position.z) / distance
        val baseLength = if (headhitter) HEADHITTER_LENGTH else HOP_LENGTH
        val length = minOf(distance, baseLength * maxOf(1.0, stride.factor))
        val checkEnd = if (headhitter) length else maxOf(length, WALL_CHECK_LENGTH * maxOf(1.0, stride.factor))
        val clearance = if (headhitter) HEADHITTER_RISE else HOP_HEIGHT
        var travelled = 0.0
        while (travelled <= checkEnd) {
            val x = position.x + dx * travelled
            val z = position.z + dz * travelled
            if (!isHopPointClear(terrain, x, position.y, z, travelled, length, clearance, headhitter)) {
                return false
            }
            travelled += HOP_SAMPLE
        }
        return true
    }

    private fun isHopPointClear(
        terrain: Terrain,
        x: Double,
        y: Double,
        z: Double,
        travelled: Double,
        length: Double,
        clearance: Double,
        headhitter: Boolean,
    ): Boolean {
        if (travelled <= length) {
            val fx = Mth.floor(x)
            val fy = Mth.floor(y - FLOOR_PROBE)
            val fz = Mth.floor(z)
            val floor = terrain.state(fx, fy, fz)
            val unsafe = !terrain.isClear(terrain.box(x, y + clearance, z)) ||
                floor.block.`is`(BlockKind.FARMLAND) ||
                Terrain.isHazard(floor) ||
                Terrain.isHazard(terrain.state(fx, fy + 1, fz))
            if (unsafe) {
                return false
            }
        }
        val hitsDescentRise = !headhitter &&
            travelled >= DESCENT_START &&
            !terrain.isClear(terrain.box(x, y + HEADHITTER_RISE, z))
        return !hitsDescentRise
    }

    /**
     * Advances [aim] to [next] if the player has flown close to or past it while airborne, so a hop never pulls back.
     *
     * @agent gemini-4-neon
     */
    fun advanceAir(position: Vec3, velocity: Vec3, next: () -> Vec3?) {
        val target = aim ?: return
        val dx = target.x - position.x
        val dz = target.z - position.z
        val behind = dx * velocity.x + dz * velocity.z <= 0.0
        if (behind || dx * dx + dz * dz < AIR_CLEAR_SQR) {
            aim = next()
        }
    }

    /**
     * Whether a two-block ceiling sits directly above [position], capping a jump's apex to a fast headhitter hop.
     *
     * @agent gemini-4-neon
     */
    private fun isHeadhitter(terrain: Terrain, position: Vec3): Boolean =
        terrain.isClear(terrain.box(position.x, position.y, position.z)) &&
            !terrain.isClear(terrain.box(position.x, position.y + HEADHITTER_CEILING, position.z))

    private companion object {
        const val HOP_DISTANCE = 2.2
        const val HEADHITTER_DISTANCE = 1.6

        /**
         * Degrees the facing may be off the aim for the push of the jump to carry the player there.
         */
        const val HOP_FACING = 20f
        const val HOP_FOOD = 10
        const val HOP_LENGTH = 3.5
        const val WALL_CHECK_LENGTH = 4.5
        const val HEADHITTER_LENGTH = 2.0
        const val DESCENT_START = 3.6
        const val AIR_CLEAR_SQR = 0.64
        const val HOP_HEIGHT = 1.25
        const val HEADHITTER_CEILING = 0.25
        const val HEADHITTER_RISE = 0.05
        const val HOP_SAMPLE = 0.5
        const val FLOOR_PROBE = 0.5
    }
}
