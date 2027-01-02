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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.Way
import net.ccbluex.agent.prediction.Ways
import net.ccbluex.agent.prediction.ground
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.world.entity.ai.attributes.Attributes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * What becomes of a mixture once more is known about the player, and what it counts against the own prediction of who
 * runs to the east.
 *
 * @agent claude-opus-5-6
 */
class AnchoredMixtureTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val START = Vec3(0.5, 0.0, 0.5)
        private val EAST = Vec3(0.28, 0.0, 0.0)
        private val WEST = EAST.reverse()
        private val EYE = Vec3(0.5, 1.62, -20.0)
    }

    private fun target(
        world: TestWorld = ground(),
        ownTrust: Double = 0.5,
        vararg ways: Way = arrayOf(Way(1.0, WEST)),
    ) = AimTarget(
        pos = START,
        height = 1.8,
        halfWidth = HALF_WIDTH,
        lead = 0.0,
        prediction = Movement.runner().prediction(world),
        mixture = Ways(START, *ways).anchored(world = world, ownTrust = ownTrust),
    )

    @Test
    fun `every way leads on from where the player is`() {
        val pos = START.add(1.0, 0.0, 0.3)
        val mixture = Ways(START, Way(0.5, EAST), Way(0.5, WEST), age = 4).anchored(pos)
        for (place in mixture.placesAfter(0.0)) assertEquals(0.0, place.feet.distanceTo(pos), 1.0E-9)
        assertEquals(pos.x + 10 * EAST.x, mixture.placesAfter(10.0).first().feet.x, 1.0E-9)
    }

    @Test
    fun `who has not moved since is on the way that stays, once the server would have told`() {
        val ways = Ways(START, Way(0.5, EAST), Way(0.5, Vec3.ZERO), age = 5)
        fun staying(isAtRest: Boolean) = ways.anchored(isAtRest = isAtRest).placesAfter(5.0)[1].weight
        assertEquals(0.5, staying(isAtRest = false), 1.0E-9)
        assertTrue(staying(isAtRest = true) > 0.8)
    }

    @Test
    fun `the own prediction counts more for short flights, old mixtures and who stands`() {
        fun share(ticks: Double, age: Int = 0, movement: Movement = Movement.runner()) =
            Ways(START, Way(1.0, EAST), age = age).anchored().ownShare(ticks, movement.prediction(ground()))
        assertTrue(share(ticks = 4.0) > share(ticks = 12.0) + 0.2)
        assertTrue(share(ticks = 12.0, age = 4) > share(ticks = 12.0) + 0.2)
        assertTrue(share(ticks = 12.0, movement = Movement()) > share(ticks = 12.0) + 0.2)
    }

    @Test
    fun `a mixture spreads as far as it does once the arrow arrives`() {
        val growing = object : Mixture by Ways(START, Way(1.0, EAST)) {
            override fun deviationAt(mode: Int, ticks: Double) = Vec3(0.1 * ticks, 0.2, 0.2)
        }
        val (soon, later) = listOf(5.0, 10.0).map {
            growing.anchored().placesAfter(it).single().varianceAlong(Vec3(1.0, 0.0, 0.0))
        }
        assertEquals(4.0, later / soon, 1.0E-9)
    }

    @Test
    fun `who is half as wide gets closer to a wall`() {
        val player = TestLevel(ground().fill(1, 0, -5, 1, 4, 5)).player(START)
        val ways = Ways(START, Way(0.5, Vec3(0.03, 0.0, 0.0)), Way(0.5, Vec3.ZERO))
        fun besideWall() = ways.anchored(player = player.toAgent()).placesAfter(10.0).first().weight
        assertEquals(0.2, besideWall(), 1.0E-9)
        assertNotNull(player.getAttribute(Attributes.SCALE)).baseValue = 0.5
        player.refreshDimensions()
        assertEquals(0.5, besideWall(), 1.0E-9)
    }

    @Test
    fun `who was right before decides where to aim`() {
        fun aside(ownTrust: Double): Double {
            val places = target(ownTrust = ownTrust).placesAfter(5.0)
            return assertNotNull(HitMap.likeliestFeet(places, 1.8, HALF_WIDTH)).x - START.x
        }
        assertTrue(aside(ownTrust = 0.9) > 0.8, "${aside(ownTrust = 0.9)}")
        assertTrue(aside(ownTrust = 0.1) < -0.8, "${aside(ownTrust = 0.1)}")
    }

    @Test
    fun `nobody is seen behind a wall`() {
        fun visibleShare(world: TestWorld): Double {
            val launch = launch(world, EYE)
            return assertNotNull(AimSearch(target(world), launch, aimHeight = null).find(Clearance.ANY)).visibleShare
        }
        assertEquals(1.0, visibleShare(ground()), 0.1)
        assertEquals(0.0, visibleShare(ground().fill(-20, 0, -5, 20, 4, -5)), 1.0E-9)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a mixture without modes or weight has no places`() {
        assertTrue(Ways(START).anchored().placesAfter(5.0).isEmpty())
        assertTrue(Ways(START, Way(0.0, EAST)).anchored().placesAfter(5.0).isEmpty())
        assertTrue(Ways(START, Way(0.0, EAST), Way(0.0, WEST)).anchored().placesAfter(5.0).isEmpty())
    }
}
