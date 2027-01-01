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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.FlightSwitch
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Where a flight sets down: over ground, never at a goal out over the void.
 *
 * @agent claude-opus-5-5
 */
class CrossingTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    /**
     * A 5x5 island at y = 0, its edge at x = 2.
     */
    private val island = TestWorld().fill(-2, 0, -2, 2, 0, 2).terrain()

    @Test
    fun goalOverTheVoidLandsAtTheNearestEdge() {
        assertEquals(feet(2, 1, 0), landingSpot(island, feet(4, 1, 0)))
    }

    @Test
    fun goalOnGroundLandsThere() {
        assertEquals(feet(1, 1, 1), landingSpot(island, feet(1, 1, 1)))
    }

    @Test
    fun goalAboveTheIslandLandsOnIt() {
        assertEquals(feet(0, 1, 0), landingSpot(island, feet(0, 3, 0)))
    }

    @Test
    fun goalFarFromGroundHasNoLandingSpot() {
        assertNull(landingSpot(island, feet(12, 1, 0)))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun flightDoesNotCancelAboveOneWidePillarWhenMomentumCarriesOverVoid() {
        val world = TestWorld()
            .fill(-2, 60, -2, 2, 60, 2)
            .fill(14, 60, 0, 14, 60, 0)
            .fill(24, 60, -2, 28, 60, 2)
        val terrain = world.terrain()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 61.0, 0.5)).apply { setOnGround(true) }
        val body = FakeAgentBody(me)
        val agent = testAgent(body)
        val flightSwitch = object : FlightSwitch {
            override var isFlying: Boolean = false
            override fun fly(on: Boolean) {
                isFlying = on
            }
        }
        val crossing = Crossing(flightSwitch, Options())
        val goal = Vec3(26.5, 61.0, 0.5)

        assertTrue(crossing.tick(agent, terrain, goal, toOpponent = false, now = 1L))
        assertTrue(flightSwitch.isFlying)

        me.setOnGround(false)
        me.setPos(8.5, 64.0, 0.5)
        assertTrue(crossing.tick(agent, terrain, goal, toOpponent = false, now = 20L))

        // Passing 3 blocks above a 1-wide pillar with fast +X velocity into void
        me.setPos(14.5, 64.0, 0.5)
        me.deltaMovement = Vec3(0.8, 0.0, 0.0).toMinecraft()
        assertTrue(
            crossing.tick(agent, terrain, goal, toOpponent = false, now = 30L),
            "Expected flight to stay on when horizontal momentum carries off 1-wide pillar into void",
        )
        assertTrue(flightSwitch.isFlying)
    }
}
