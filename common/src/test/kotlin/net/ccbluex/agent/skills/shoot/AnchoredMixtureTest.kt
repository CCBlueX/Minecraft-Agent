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
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.Velocity
import net.ccbluex.agent.prediction.Way
import net.ccbluex.agent.prediction.Ways
import net.ccbluex.agent.prediction.ground
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What becomes of a mixture once more is known about the player.
 */
class AnchoredMixtureTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val START = Vec3(0.5, 0.0, 0.5)
        private val EAST = Vec3(0.28, 0.0, 0.0)
    }

    private fun Movement.own() = aimPoints(ground(), eye = Vec3(0.5, 1.62, -20.0))

    @Test
    fun `every way leads on from where the player is`() {
        val pos = START.add(1.0, 0.0, 0.3)
        val mixture = Ways(START, Way(0.5, EAST), Way(0.5, EAST.reverse()), age = 4).anchored(pos)
        for (mode in 0 until mixture.modeCount) {
            assertEquals(0.0, mixture.feetAt(mode, 0.0).distanceTo(pos), 1.0E-9)
        }
        assertEquals(pos.x + 10 * EAST.x, mixture.feetAt(0, 10.0).x, 1.0E-9)
    }

    @Test
    fun `who has not moved since is on the way that stays, once the server would have told`() {
        val ways = Ways(START, Way(0.5, EAST), Way(0.5, Vec3.ZERO), age = 5)
        fun staying(staleTicks: Int): Double {
            val standing = Movement().apply { velocity = Velocity(0.0, 0.0, 0.0, staleTicks = staleTicks) }
            return ways.anchored(own = standing.own()).weight(1)
        }
        assertEquals(0.5, staying(staleTicks = 0), 1.0E-9)
        assertTrue(staying(staleTicks = 5) > 0.8)
    }

    @Test
    fun `the own prediction counts more for short flights, old mixtures and who stands`() {
        fun share(ticks: Double, age: Int = 0, movement: Movement = Movement.runner()) =
            Ways(START, Way(1.0, EAST), age = age).anchored(own = movement.own()).ownShare(ticks)
        assertTrue(share(ticks = 4.0) > share(ticks = 12.0) + 0.2)
        assertTrue(share(ticks = 12.0, age = 4) > share(ticks = 12.0) + 0.2)
        assertTrue(share(ticks = 12.0, movement = Movement()) > share(ticks = 12.0) + 0.2)
    }

    @Test
    fun `a mixture spreads as far as it does once the arrow arrives`() {
        val growing = object : Mixture by Ways(START, Way(1.0, EAST)) {
            override fun deviationAt(mode: Int, ticks: Double) = Vec3(0.1 * ticks, 0.2, 0.2)
        }
        val mixture = AnchoredMixture(
            mixture = growing,
            pos = START,
            height = 1.8,
            halfWidth = HALF_WIDTH,
            lead = 2.0,
            own = null,
            ownTrust = 0.5,
        )
        assertEquals(1.44, mixture.covarianceAt(0, 10.0).varianceAlong(Vec3(1.0, 0.0, 0.0)), 1.0E-9)
    }

    @Test
    fun `x and z that go together spread along their diagonal`() {
        val covariance = Covariance(Vec3(0.5, 0.5, 0.5), correlation = 0.8)
        val along = covariance.varianceAlong(Vec3(1.0, 0.0, 1.0).normalize())
        assertTrue(along > 2 * covariance.varianceAlong(Vec3(1.0, 0.0, -1.0).normalize()))
    }
}
