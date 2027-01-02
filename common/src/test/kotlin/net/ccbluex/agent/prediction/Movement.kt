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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.simulation.PlayerMotion.Companion.PLAIN_FRICTION
import net.ccbluex.agent.skills.shoot.HitMap
import net.ccbluex.agent.v26_4_1.toAgent
import kotlin.test.assertNotNull

/**
 * Open ground whose top is at y 0, which is where a [Movement] starts.
 */
internal fun ground(maxZ: Int = 20) = TestWorld().fill(-20, -1, -20, 20, -1, maxZ)

/**
 * How a player moves in a test: it stands on open ground unless told otherwise, and presses the [keys] that keep it as
 * fast as it is.
 *
 * From LiquidBounce: [AutoBowMotionPredictorTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictorTest.kt#L83-L140)
 *
 * @agent claude-opus-5-6
 */
internal class Movement {
    var pos = Vec3(0.5, 0.0, 0.5)
    var delta = Vec3.ZERO
    var keys: Vec3? = null
    var yRot = 0f
    var xRot = 0f
    var flags = Sample.ON_GROUND
    var jumps = 0
    var average: Vec3? = null
    var turn = 0f
    var isViewFrozen = false
    var staleTicks = 0
    var stillTicks = 0
    var isSettled = true
    var isBuilding = false
    var opponentDistance = Double.POSITIVE_INFINITY

    fun kinematics(): Kinematics {
        val isOnGround = flags and Sample.ON_GROUND != 0
        val drag = Momentum.drag(isOnGround, PLAIN_FRICTION)
        val held = delta.horizontal().scale((1.0 - drag) / Momentum.push(isOnGround, PLAIN_FRICTION))
        return Kinematics(
            sample = Sample(
                tick = 40,
                pos = pos,
                yRot = yRot,
                xRot = xRot,
                flags = flags,
                friction = PLAIN_FRICTION,
                updateInterval = 2,
            ),
            momentum = Momentum(delta, keys ?: held, drag),
            staleTicks = staleTicks,
            jumps = jumps,
            average = average ?: delta.horizontal(),
            turn = turn,
            isViewFrozen = isViewFrozen,
            stillTicks = stillTicks,
            isSettled = isSettled,
            isBuilding = isBuilding,
            opponentDistance = opponentDistance,
        )
    }

    fun prediction(world: TestWorld) = PlayerPrediction.of(TestLevel(world).toAgent(), null, kinematics())

    fun positionAfter(ticks: Double, world: TestWorld = ground()): Vec3 =
        assertNotNull(HitMap.likeliestFeet(prediction(world).placesAfter(ticks), height = 1.8, HALF_WIDTH))

    companion object {
        /**
         * Someone who runs to the east.
         */
        fun runner() = Movement().apply {
            delta = Vec3(0.28, 0.0, 0.0)
            yRot = -90f
            flags = Sample.ON_GROUND or Sample.SPRINTING
        }
    }
}
