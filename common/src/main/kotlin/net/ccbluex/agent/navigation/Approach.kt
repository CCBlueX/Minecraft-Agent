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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.route.NearDestination

/**
 * The point of the block the player stands in closest to [goal], if that block is close enough to it. Searches
 * measure from block centers, so they end in such a block before the player itself is close enough.
 *
 * From LiquidBounce: [Navigator.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/Navigator.kt#L466-L479)
 *
 * @agent claude-fable-5-2
 */
internal fun NavigationContext.finalApproach(goal: Vec3, radius: Double): Vec3? {
    val player = body.player
    val position = player.position()
    val feet = BlockPos.containing(position)
    if (!NearDestination(goal, radius).isGoal(feet)) {
        return null
    }

    val margin = player.bbWidth / 2.0
    return Vec3(
        goal.x.coerceIn(feet.x + margin, feet.x + 1.0 - margin),
        position.y,
        goal.z.coerceIn(feet.z + margin, feet.z + 1.0 - margin),
    )
}
