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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.Way
import net.ccbluex.agent.prediction.Ways
import net.ccbluex.agent.prediction.ground
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A runner 20 blocks away who by its own movement goes on to the east, and by a mixture to the west.
 */
class MixedOddsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val START = Vec3(0.5, 0.0, 0.5)
        private val EAST = Vec3(0.28, 0.0, 0.0)
        private val EYE = Vec3(0.5, 1.62, -20.0)
        private val NORTH_TO_SOUTH = Vec3(0.0, 0.0, 1.0)
    }

    private val own = Movement.runner().aimPoints(ground(), EYE)

    private fun odds(
        ticks: Double,
        launch: Launch = launch(ground(), EYE),
        ownTrust: Double = 0.5,
        vararg ways: Way = arrayOf(Way(1.0, EAST.reverse())),
    ) = MixedOdds(Ways(START, *ways).anchored(own = own, ownTrust = ownTrust), launch, ticks)

    @Test
    fun `who was right before decides where to aim`() {
        fun aside(ownTrust: Double) = odds(ticks = 5.0, ownTrust = ownTrust).bestPoint(NORTH_TO_SOUTH).x - START.x
        assertTrue(aside(ownTrust = 0.9) > 1.0, "${aside(ownTrust = 0.9)}")
        assertTrue(aside(ownTrust = 0.1) < -1.0, "${aside(ownTrust = 0.1)}")
    }

    @Test
    fun `a mixture alone does not make a far shot likely`() {
        val odds = odds(ticks = 14.0)
        fun hitChance(distance: Double) =
            odds.cautiousHitChance(odds.middles.first(), NORTH_TO_SOUTH, ticks = 14.0, distance = distance)
        assertTrue(hitChance(distance = 40.0) < hitChance(distance = 20.0) - 0.1)
    }

    @Test
    fun `a way through a wall is an unlikely one`() {
        fun likeliest(world: TestWorld) = odds(
            ticks = 12.0,
            launch = launch(world, EYE),
            ways = arrayOf(Way(0.6, EAST), Way(0.4, EAST.reverse())),
        ).mostLikely.first()
        assertEquals(0, likeliest(ground()))
        assertEquals(1, likeliest(ground().fill(2, 0, -5, 2, 2, 5)))
    }

    @Test
    fun `nobody is seen behind a wall`() {
        fun visibleShare(world: TestWorld): Double {
            val launch = launch(world, EYE)
            return odds(ticks = 6.0, launch = launch).visibleShare(launch, Flight(ViewRotation.ZERO, 6.0))
        }
        assertEquals(1.0, visibleShare(ground()), 1.0E-9)
        assertEquals(0.0, visibleShare(ground().fill(-20, 0, -5, 20, 4, -5)), 1.0E-9)
    }
}
