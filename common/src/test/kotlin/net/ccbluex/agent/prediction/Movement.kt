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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestWorld

/**
 * Open ground whose top is at y 0, which is where a [Movement] starts.
 */
internal fun ground(maxZ: Int = 20) = TestWorld().fill(-20, -1, -20, 20, -1, maxZ)

/**
 * How a player moves in a test: it stands on open ground unless told otherwise.
 *
 * From LiquidBounce: [AutoBowMotionPredictorTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictorTest.kt#L83-L140)
 */
internal class Movement {
    var pos = Vec3(0.5, 0.0, 0.5)
    var velocity = Velocity(0.0, 0.0, 0.0)
    var averageVelocity: Vec3? = null
    var yRot = 0f
    var xRot = 0f
    var flags = Sample.ON_GROUND
    var turnRate = 0.0
    var recentTurn = 0.0
    var straightness = 1.0
    var reversals = 0
    var stillTicks = 0
    var confinement = 10.0
    var center: Vec3? = null
    var airShare = 0.0
    var jumps = 0
    var recentRise = 0.0
    var isBuilding = false
    var nearestOther: OtherPlayer? = null

    fun kinematics() = Kinematics(
        sample = Sample(tick = 40, pos = pos, yRot = yRot, xRot = xRot, flags = flags),
        velocity = velocity,
        turnRate = turnRate,
        recentTurn = recentTurn,
        habits = Habits(
            ticks = 40,
            averageVelocity = averageVelocity ?: Vec3(velocity.x, 0.0, velocity.z),
            center = center ?: pos,
            confinement = confinement,
            airShare = airShare,
            straightness = straightness,
            persistence = Persistence.UNKNOWN,
            jumps = jumps,
            reversals = reversals,
            stillTicks = stillTicks,
            recentRise = recentRise,
        ),
        isBuilding = isBuilding,
        nearestOther = nearestOther,
    )

    companion object {
        /**
         * Someone who runs to the east.
         */
        fun runner() = Movement().apply {
            velocity = Velocity(0.28, 0.0, 0.0)
            yRot = -90f
            flags = Sample.ON_GROUND or Sample.SPRINTING
        }
    }
}
