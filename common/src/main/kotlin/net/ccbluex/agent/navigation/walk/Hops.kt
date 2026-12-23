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

import net.ccbluex.agent.math.BlockPos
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
     * Where the sprint hop in the air goes; the steps it passes over lie behind the player.
     */
    var aim: Vec3? = null
        private set

    fun clear() {
        aim = null
    }

    /**
     * Whether to jump now towards [aim], which then stays the aim until [advanceAir] or the landing.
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
     * waits until the player turned to the aim.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun canHop(position: Vec3, aim: Vec3): Boolean {
        val able = player.onGround() && player.isSprinting && player.foodData.foodLevel > HOP_FOOD
        if (!able) {
            return false
        }
        if (abs(Mth.wrapDegrees(aim.subtract(position).yRot - context.body.movementYRot)) > HOP_FACING) {
            return false
        }

        val terrain = Terrain.live(context.body.level)
        val isHeadhitter = hasCeiling(terrain, position)
        val nearest = if (isHeadhitter) 1.6 else HOP_DISTANCE
        return position.horizontalDistanceTo(aim) >= nearest && isWayClear(terrain, position, aim, isHeadhitter)
    }

    /**
     * Whether nothing is in the way as far as the hop goes at the measured speed, and a block further nothing it
     * would run into on its way down. A headhitter, a jump under a ceiling right over the head, is short.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun isWayClear(terrain: Terrain, position: Vec3, aim: Vec3, isHeadhitter: Boolean): Boolean {
        val distance = position.horizontalDistanceTo(aim)
        val dx = (aim.x - position.x) / distance
        val dz = (aim.z - position.z) / distance
        val pace = maxOf(1.0, stride.factor)
        val rise = if (isHeadhitter) LOW_RISE else HOP_HEIGHT
        val length = minOf(distance, (if (isHeadhitter) 2.0 else HOP_LENGTH) * pace)
        val descent = if (isHeadhitter) length else 4.5 * pace
        return generateSequence(0.0) { it + HOP_SAMPLE }.takeWhile { it <= descent }.all { travelled ->
            val point = position.add(dx * travelled, 0.0, dz * travelled)
            val lands = isHeadhitter || travelled < DESCENT_START || isClear(terrain, point, LOW_RISE)
            lands && (travelled > length || isClear(terrain, point, rise) && isSafe(terrain, point))
        }
    }

    private fun isClear(terrain: Terrain, point: Vec3, rise: Double): Boolean =
        terrain.isClear(terrain.box(point.x, point.y + rise, point.z))

    /**
     * Whether nothing at [point] or under it hurts or gets trampled.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun isSafe(terrain: Terrain, point: Vec3): Boolean {
        val pos = BlockPos.containing(point.x, point.y - FLOOR_PROBE, point.z)
        val floor = terrain.state(pos.x, pos.y, pos.z)
        return !floor.block.`is`(BlockKind.FARMLAND) && !Terrain.isHazard(floor) &&
            !Terrain.isHazard(terrain.state(pos.x, pos.y + 1, pos.z))
    }

    /**
     * Moves [aim] on to [next] once the player flew close to it or past it, so a hop never turns back.
     *
     * @agent gemini-4-neon
     */
    fun advanceAir(position: Vec3, velocity: Vec3, next: () -> Vec3?) {
        val target = aim ?: return
        if (isBehindOrNear(target, position, velocity, near = 0.8)) {
            aim = next()
        }
    }

    /**
     * Whether a ceiling two blocks over the floor at [position] cuts a jump short.
     *
     * @agent gemini-4-neon
     */
    private fun hasCeiling(terrain: Terrain, position: Vec3): Boolean =
        isClear(terrain, position, 0.0) && !isClear(terrain, position, 0.25)

    private companion object {
        const val HOP_DISTANCE = 2.2

        /**
         * Degrees the facing may be off the aim for the push of the jump to carry the player there.
         */
        const val HOP_FACING = 20f
        const val HOP_FOOD = 10
        const val HOP_LENGTH = 3.5
        const val HOP_HEIGHT = 1.25

        /**
         * Blocks along a hop from which it comes down, where a block may no longer rise over the floor.
         */
        const val DESCENT_START = 3.6

        /**
         * Just over the floor, to leave it out.
         */
        const val LOW_RISE = 0.05
        const val HOP_SAMPLE = 0.5
        const val FLOOR_PROBE = 0.5
    }
}
