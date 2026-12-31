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

/**
 * How a player moves in a test: it stands on open ground unless told otherwise.
 *
 * From LiquidBounce: [AutoBowMotionPredictorTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictorTest.kt#L83-L140)
 */
internal class Movement {
    var pos = Vec3(0.5, 0.0, 0.5)
    var velocity = Velocity(0.0, 0.0, 0.0)
    var yRot = 0f
    var flags = Sample.ON_GROUND
    var turnRate = 0.0
    var straightness = 1.0
    var reversals = 0
    var stillTicks = 0
    var confinement = 10.0
    var center: Vec3? = null
    var airShare = 0.0
    var nearestOther: OtherPlayer? = null

    fun kinematics() = Kinematics(
        sample = Sample(tick = 40, pos = pos, yRot = yRot, xRot = 0f, flags = flags),
        velocity = velocity,
        turnRate = turnRate,
        recentTurn = 0.0,
        habits = Habits(
            ticks = 40,
            averageVelocity = Vec3(velocity.x, 0.0, velocity.z),
            center = center ?: pos,
            confinement = confinement,
            airShare = airShare,
            straightness = straightness,
            persistence = Persistence.UNKNOWN,
            jumps = 0,
            reversals = reversals,
            stillTicks = stillTicks,
            recentRise = 0.0,
        ),
        isBridging = false,
        nearestOther = nearestOther,
    )
}
