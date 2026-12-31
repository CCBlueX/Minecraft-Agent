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

package net.ccbluex.agent.skills.shoot.mixture

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.skills.shoot.Clearance
import net.ccbluex.agent.skills.shoot.Launch
import net.ccbluex.agent.skills.shoot.Solution
import net.ccbluex.agent.v26_3.toAgent
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * Where arrows go when a player 24 blocks away may go one of several ways, without a prediction of our own.
 */
class SolverTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val FEET = TestWorld.feet(0, 1, 24)
        private val EAST = Vec3(0.25, 0.0, 0.0)
        private val WEST = EAST.reverse()
    }

    private class Way(val weight: Double, val step: Vec3, val deviation: Double = 0.2)

    private class Ways(override val age: Int, private val ways: List<Way>) : Mixture {
        override val origin = FEET
        override val packetAge = 0
        override val modes = ways.size

        override fun weight(mode: Int) = ways[mode].weight
        override fun offsetAt(ticks: Double): Vec3 = ways.maxBy { it.weight }.step.scale(ticks)
        override fun offsetAt(mode: Int, ticks: Double): Vec3 = ways[mode].step.scale(ticks)
        override fun deviationAt(mode: Int, ticks: Double) = ways[mode].deviation.let { Vec3(it, it, it) }
        override fun correlationAt(mode: Int, ticks: Double) = 0.0
    }

    private fun solve(
        vararg ways: Way,
        world: TestWorld = TestWorld.flat(),
        age: Int = 0,
        moved: Vec3 = Vec3.ZERO,
        clearance: Clearance = Clearance.WIDE,
    ): Solution? {
        val shooter = TestLevel(world).player(TestWorld.feet(0, 1, 0)).toAgent()
        val eye = shooter.eyePosition
        val launch = Launch(shooter.level(), shooter, eye, source = eye.subtract(0.0, 0.1, 0.0), speed = 3.0)
        val modes = Modes(
            mixture = Ways(age, ways.toList()),
            pos = FEET.add(moved),
            height = 1.8,
            lead = 0.0,
            own = null,
            ownTrust = 0.5,
        )
        return Solver(modes, launch).solve(clearance)
    }

    /**
     * How far the arrow gets to the east of where the player was.
     */
    private fun Solution?.aside(): Double = assertNotNull(this).let { it.launch.arrivalOf(it.flight).x - FEET.x }

    @Test
    fun `the likelier way is aimed at`() {
        assertTrue(solve(Way(0.7, EAST), Way(0.3, WEST)).aside() > 1.5)
        assertTrue(solve(Way(0.3, EAST), Way(0.7, WEST)).aside() < -1.5)
    }

    @Test
    fun `an arrow meets a way where the player is on it by then`() {
        val solution = assertNotNull(solve(Way(1.0, EAST)))
        assertEquals(EAST.x * solution.flight.ticks, solution.aside(), 0.05)
        assertTrue(solution.hitChance > 0.75, "hits with ${solution.hitChance}")
    }

    @Test
    fun `the way a player took since is the likely one`() {
        val ways = arrayOf(Way(0.5, EAST), Way(0.5, WEST))
        assertTrue(solve(*ways, age = 4, moved = EAST.scale(4.0)).aside() > 2.0)
        assertTrue(solve(*ways, age = 4, moved = WEST.scale(4.0)).aside() < -2.0)
    }

    @Test
    fun `a way into a wall is an unlikely one`() {
        val wall = TestWorld.flat().fill(2, 1, 20, 3, 5, 28)
        assertTrue(solve(Way(0.6, EAST), Way(0.4, WEST)).aside() > 1.5)
        assertTrue(solve(Way(0.6, EAST), Way(0.4, WEST), world = wall).aside() < -1.5)
    }

    @Test
    fun `a player on its way over a slab is higher there`() {
        val slabs = TestWorld.flat().fill(1, 1, 20, 6, 1, 28, Blocks.SMOOTH_STONE_SLAB.defaultBlockState())
        val level = assertNotNull(solve(Way(1.0, EAST)))
        val raised = assertNotNull(solve(Way(1.0, EAST), world = slabs))
        assertEquals(0.5, raised.launch.arrivalOf(raised.flight).y - level.launch.arrivalOf(level.flight).y, 0.1)
    }

    @Test
    fun `the less is known the less likely is a hit`() {
        val chances = listOf(0.1, 0.4, 1.0).map { assertNotNull(solve(Way(1.0, EAST, deviation = it))).hitChance }
        assertEquals(chances.sortedDescending(), chances)
        assertTrue(chances.last() < 0.5 * chances.first())
    }

    @Test
    fun `a wall leaves only a shot through it`() {
        val wall = TestWorld.flat().fill(-20, 1, 10, 20, 12, 10)
        assertNull(solve(Way(1.0, EAST), world = wall))
        assertNull(solve(Way(1.0, EAST), world = wall, clearance = Clearance.CLEAR))
        assertNotNull(solve(Way(1.0, EAST), world = wall, clearance = Clearance.ANY))
    }
}
