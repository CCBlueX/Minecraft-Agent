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
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun canHop(position: Vec3, aim: Vec3): Boolean {
        val distance = position.horizontalDistanceTo(aim)
        val able = player.onGround() && player.isSprinting && player.foodData.foodLevel > HOP_FOOD
        if (!able || distance < Hop.LOW.distance) {
            return false
        }
        val traits = player.motionTraits()
        val hop = if (player.isHeadClear(0.25)) Hop.OPEN else Hop.LOW
        val higher = if (hop == Hop.OPEN) traits.maxRise - hop.height else 0.0
        val farther = higher.coerceAtLeast(0.0)
        if (distance < hop.distance + farther) {
            return false
        }
        if (abs(Mth.wrapDegrees(aim.subtract(position).yRot - context.body.movementYRot)) > HOP_FACING) {
            return false
        }

        val terrain = Terrain.live(context.body.level, traits)
        val dx = (aim.x - position.x) / distance
        val dz = (aim.z - position.z) / distance
        val length = minOf(distance, (hop.length + farther) * maxOf(1.0, stride.factor))
        var travelled = 0.0
        while (travelled <= length) {
            val x = position.x + dx * travelled
            val z = position.z + dz * travelled
            val floor = terrain.state(Mth.floor(x), Mth.floor(position.y - FLOOR_PROBE), Mth.floor(z))
            val box = terrain.box(x, position.y + hop.height + higher, z)
            if (!terrain.isClear(box) || floor.block.`is`(BlockKind.FARMLAND)) return false
            travelled += HOP_SAMPLE
        }
        return true
    }

    /**
     * How far away the aim of a hop is at least, and how far and high the hop of a vanilla player goes.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private enum class Hop(val distance: Double, val length: Double, val height: Double) {
        OPEN(distance = 4.0, length = 3.5, height = 1.25),

        /**
         * Under a ceiling two blocks high.
         */
        LOW(distance = 1.6, length = 2.0, height = 0.05),
    }

    private companion object {
        /**
         * Degrees the facing may be off the aim for the push of the jump to carry the player there.
         */
        const val HOP_FACING = 15f
        const val HOP_FOOD = 10
        const val HOP_SAMPLE = 0.5
        const val FLOOR_PROBE = 0.5
    }
}
