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
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * Two guesses about a runner, checked against where it went.
 */
class TrustTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val STEP = 0.25
    }

    private val runner = TestLevel(TestWorld.flat()).player(TestWorld.feet(0, 1, 20))
    private val trails = Trails()
    private val trust = Trust(
        prior = doubleArrayOf(0.4, 0.6),
        checks = listOf(Trust.Check(ticks = 4, deviation = 0.4, memory = 0.8)),
        benefitOfDoubt = 0.1,
        limits = 0.1..0.9,
    )
    private var tick = 0

    /**
     * It runs on while [first] and [second] say how fast it does.
     */
    private fun run(ticks: Int, first: Double, second: Double) = repeat(ticks) {
        runner.setPos(runner.position().add(STEP, 0.0, 0.0))
        trails.record(listOf(runner.toAgent()), ++tick)
        trust.update(trails, tick)
        val pos = runner.toAgent().position()
        trust.record(runner.uuid, tick) { ahead ->
            arrayOf(pos.add(Vec3(first * ahead, 0.0, 0.0)), pos.add(Vec3(second * ahead, 0.0, 0.0)))
        }
    }

    private fun shares() = assertNotNull(trust[runner.uuid]).toList()

    @Test
    fun `nothing is said before a guess is due`() {
        run(ticks = 4, first = STEP, second = STEP)
        assertNull(trust[runner.uuid])
        run(ticks = 1, first = STEP, second = STEP)
        assertNotNull(trust[runner.uuid])
    }

    @Test
    fun `the guess that comes true is trusted, the other never given up`() {
        run(ticks = 30, first = STEP, second = -STEP)
        assertEquals(0.9, shares()[0], 0.03)
        assertEquals(0.1, shares()[1], 0.03)
    }

    @Test
    fun `guesses that are equally good go back to what was thought before`() {
        run(ticks = 30, first = STEP, second = -STEP)
        run(ticks = 40, first = STEP, second = STEP)
        assertEquals(0.4, shares()[0], 0.01)
        assertEquals(0.6, shares()[1], 0.01)
    }

    @Test
    fun `who is gone is forgotten`() {
        run(ticks = 10, first = STEP, second = -STEP)
        assertTrue(shares()[0] > 0.4)
        trails.record(emptyList(), ++tick)
        trust.update(trails, tick)
        assertNull(trust[runner.uuid])
    }
}
