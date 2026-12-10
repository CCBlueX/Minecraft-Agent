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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.world.BlockGetter
import kotlin.math.floor

/**
 * Steps under water and coming up for air on the way.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L463-L497)
 *
 * @agent claude-fable-5-2
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Swimming(private val context: NavigationContext) {

    private val player get() = context.body.player
    private var breathing = false

    /**
     * Sprinting under water swims in the pose that also fits through gaps one block high.
     */
    fun swim(keys: MovementKeys, frameYRot: Float, step: Step): Movement {
        val position = player.position()
        val target = step.feet.add(0.0, SWIM_LEVEL, 0.0)
        val rise = target.y - position.y

        keys.directionalInput = centerInput(position, target, frameYRot)
        keys.jump = rise > SWIM_TOLERANCE
        keys.sneak = rise < -SWIM_TOLERANCE
        return Movement(target, sprint = true, dive = true)
    }

    fun isShortOfAir() = !player.isEyeInWater() && player.airSupply < player.maxAirSupply

    /**
     * Whether to come up for air and stay until it is full, which a long swim close under the surface needs.
     */
    fun breathes(): Boolean {
        breathing = when {
            !player.isInWater || player.airSupply >= player.maxAirSupply -> false
            player.airSupply < player.maxAirSupply * LOW_AIR -> isAirAbove()
            else -> breathing
        }
        return breathing
    }

    /**
     * @agent claude-fable-5-2
     * @agent gemini-4-neon
     */
    private fun isAirAbove(): Boolean {
        val headY = BlockPos.containing(player.eyePosition).y
        val box = player.boundingBox
        val level = context.body.level
        val minX = floor(box.minX).toInt()
        val maxX = floor(box.maxX - 1.0E-7).toInt()
        val minZ = floor(box.minZ).toInt()
        val maxZ = floor(box.maxZ - 1.0E-7).toInt()
        for (dy in 0..AIR_SEARCH) {
            val y = headY + dy
            val slice = AABB(box.minX, y.toDouble(), box.minZ, box.maxX, y + 1.0, box.maxZ)
            if (!level.noBlockCollision(player, slice)) {
                return false
            }
            if (isDryLayer(level, minX, maxX, y, minZ, maxZ)) {
                return true
            }
        }
        return false
    }

    private fun isDryLayer(level: BlockGetter, minX: Int, maxX: Int, y: Int, minZ: Int, maxZ: Int): Boolean {
        for (x in minX..maxX) {
            for (z in minZ..maxZ) {
                if (!level.getBlockState(BlockPos(x, y, z)).fluidState.isEmpty) {
                    return false
                }
            }
        }
        return true
    }

    private companion object {
        /**
         * Above the feet block: the middle of the room a swimming player has in a gap one block high.
         */
        const val SWIM_LEVEL = 0.2
        const val SWIM_TOLERANCE = 0.15
        const val LOW_AIR = 0.3
        const val AIR_SEARCH = 4
    }
}
