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
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.Way
import net.ccbluex.agent.prediction.Ways
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertNotNull

/**
 * Where arrows go when a player 24 blocks away may go one of several ways.
 */
class AimSearchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val FEET = TestWorld.feet(0, 1, 24)
        private val EAST = Vec3(0.25, 0.0, 0.0)
        private val WEST = EAST.reverse()
    }

    private fun aim(
        vararg ways: Way,
        world: TestWorld = TestWorld.flat(),
        age: Int = 0,
        moved: Vec3 = Vec3.ZERO,
        clearance: Clearance = Clearance.WIDE,
        feet: Vec3 = FEET,
    ): Found? {
        val mixture = Ways(feet, *ways, age = age).anchored(feet.add(moved), world)
        val target = AimTarget(feet.add(moved), height = 1.8, HALF_WIDTH, lead = 0.0, prediction = null, mixture)
        return AimSearch(target, launch(world), aimHeight = null).find(clearance)
    }

    /**
     * Who stands 20 blocks away, seen from its feet.
     */
    private fun arrival(
        movement: Movement = Movement(),
        height: Double = 1.8,
        world: TestWorld = TestWorld.flat(),
        aimHeight: Double? = null,
    ): Vec3 {
        val feet = TestWorld.feet(0, 1, 20)
        val target = movement.apply { pos = feet }.target(world, height)
        val aim = assertNotNull(AimSearch(target, launch(world), aimHeight).find(Clearance.CLEAR))
        return aim.launch.arrivalOf(aim.flight).subtract(feet)
    }

    /**
     * How far the arrow gets to the east of where the player was.
     */
    private fun Found?.aside(): Double = assertNotNull(this).let { it.launch.arrivalOf(it.flight).x - FEET.x }

    @Test
    fun `the likelier way is aimed at`() {
        assertTrue(aim(Way(0.7, EAST), Way(0.3, WEST)).aside() > 1.5)
        assertTrue(aim(Way(0.3, EAST), Way(0.7, WEST)).aside() < -1.5)
    }

    @Test
    fun `an arrow meets a way where the player is on it by then`() {
        val aim = assertNotNull(aim(Way(1.0, EAST)))
        assertEquals(EAST.x * aim.flight.ticks, aim.aside(), 0.05)
        assertTrue(aim.hitChance > 0.75, "hits with ${aim.hitChance}")
    }

    @Test
    fun `an arrow meets a way however far off it is`() {
        for (distance in 12..44 step 2) {
            val feet = TestWorld.feet(0, 1, distance)
            val aim = assertNotNull(aim(Way(1.0, EAST), clearance = Clearance.ANY, feet = feet))
            assertEquals(EAST.x * aim.flight.ticks, aim.aside(), 0.08, "$distance blocks away")
        }
    }

    @Test
    fun `the way a player took since is the likely one`() {
        val ways = arrayOf(Way(0.5, EAST), Way(0.5, WEST))
        assertTrue(aim(*ways, age = 4, moved = EAST.scale(4.0)).aside() > 2.0)
        assertTrue(aim(*ways, age = 4, moved = WEST.scale(4.0)).aside() < -2.0)
    }

    @Test
    fun `a way into a wall is an unlikely one`() {
        val wall = TestWorld.flat().fill(2, 1, 20, 3, 5, 28)
        assertTrue(aim(Way(0.6, EAST), Way(0.4, WEST)).aside() > 1.5)
        assertTrue(aim(Way(0.6, EAST), Way(0.4, WEST), world = wall).aside() < -1.5)
    }

    @Test
    fun `a player on its way over a slab is higher there`() {
        val slabs = TestWorld.flat().fill(1, 1, 20, 6, 1, 28, Blocks.SMOOTH_STONE_SLAB.defaultBlockState())
        val level = assertNotNull(aim(Way(1.0, EAST)))
        val raised = assertNotNull(aim(Way(1.0, EAST), world = slabs))
        assertEquals(0.5, raised.launch.arrivalOf(raised.flight).y - level.launch.arrivalOf(level.flight).y, 0.1)
    }

    @Test
    fun `who hides up to the chest is aimed at above that`() {
        val fence = TestWorld.flat().fill(-20, 1, 23, 20, 1, 23)
        val open = assertNotNull(aim(Way(1.0, Vec3.ZERO)))
        val hidden = assertNotNull(aim(Way(1.0, Vec3.ZERO), world = fence, clearance = Clearance.CLEAR))
        assertTrue(open.launch.arrivalOf(open.flight).y < FEET.y + 1.0)
        assertTrue(hidden.launch.arrivalOf(hidden.flight).y > FEET.y + 1.0)
    }

    @Test
    fun `the less is known the less likely is a hit`() {
        val chances = listOf(0.1, 0.4, 1.0).map { assertNotNull(aim(Way(1.0, EAST, deviation = it))).hitChance }
        assertEquals(chances.sortedDescending(), chances)
        assertTrue(chances.last() < 0.5 * chances.first())
    }

    @Test
    fun `the middle of the body is aimed at, unless the host wants another height`() {
        assertEquals(0.9, arrival().y, 0.01)
        assertEquals(0.3, arrival(height = 0.6).y, 0.01)
        assertEquals(1.62, arrival(aimHeight = 0.9).y, 0.01)
        assertEquals(0.18, arrival(aimHeight = 0.1).y, 0.01)
    }

    @Test
    fun `an arrow goes past a post in front of the body`() {
        val post = TestWorld.flat().fill(0, 1, 19, 0, 3, 19, Blocks.OAK_FENCE.defaultBlockState())
        assertEquals(0.0, arrival().x, 0.01)
        assertEquals(0.2, abs(arrival(world = post).x), 0.03)
    }

    @Test
    fun `a wall leaves only a shot through it`() {
        val wall = TestWorld.flat().fill(-20, 1, 10, 20, 12, 10)
        assertNull(aim(Way(1.0, EAST), world = wall))
        assertNull(aim(Way(1.0, EAST), world = wall, clearance = Clearance.CLEAR))
        assertNotNull(aim(Way(1.0, EAST), world = wall, clearance = Clearance.ANY))
    }
}
