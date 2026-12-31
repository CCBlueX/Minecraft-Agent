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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.EntityHitResult
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.Mechanics
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.item.BowItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertIs

/**
 * [SimulatedArrow] shot east at a stone wall at x 10, against AbstractArrow worked through by hand: each tick moves by
 * the velocity, which then keeps 99% and loses 0.05 to gravity.
 *
 * @agent claude-opus-5-5
 */
class SimulatedArrowTest {

    /**
     * A floor at y 0 and a wall at x 10 up to y 5.
     */
    private fun walled() = TestWorld.flat().fill(10, 1, -5, 10, 5, 5)

    private val start = Vec3(0.5, 2.5, 0.5)
    private val east = Vec3(3.0, 0.0, 0.0)

    private fun flyUntilHit(arrow: SimulatedArrow): HitResult {
        repeat(MAX_TICKS) {
            arrow.tick()?.let { return it }
        }
        error("no hit after $MAX_TICKS ticks")
    }

    @Test
    fun `a tick moves by the deltaMovement, then drag and gravity`() {
        val arrow = SimulatedArrow(walled(), null, start, east)

        assertNull(arrow.tick())
        assertEquals(Vec3(3.5, 2.5, 0.5), arrow.pos)
        assertEquals(2.97, arrow.deltaMovement.x, 1.0E-12)
        assertEquals(-0.05, arrow.deltaMovement.y, 1.0E-9)
    }

    @Test
    fun `the arrow sticks in the wall`() {
        val arrow = SimulatedArrow(walled(), null, start, east)

        val hit = assertIs<BlockHitResult>(flyUntilHit(arrow))
        assertEquals(10.0, hit.location.x, 1.0E-9)
        assertTrue(arrow.isInGround)
        assertEquals(hit.location, arrow.pos)
        assertNull(arrow.tick(), "stays where it hit")
        assertEquals(hit.location, arrow.pos)
    }

    @Test
    fun `a player in the way is hit before the wall`() {
        val level = TestLevel(walled())
        val target = level.player(TestWorld.feet(6, 1, 0))

        val hit = assertIs<EntityHitResult>(flyUntilHit(SimulatedArrow(level.toAgent(), start, east)))
        assertSame(target.toAgent(), hit.entity)
        assertEquals(target.boundingBox.minX, hit.location.x, 1.0E-9)
    }

    @Test
    fun `without entity hits it flies through the player`() {
        val level = TestLevel(walled())
        level.player(TestWorld.feet(6, 1, 0))

        assertIs<BlockHitResult>(flyUntilHit(SimulatedArrow(level.toAgent(), start, east, collideEntities = false)))
    }

    @Test
    fun `a player behind the wall is not hit`() {
        val level = TestLevel(walled())
        level.player(TestWorld.feet(11, 1, 0))

        assertIs<BlockHitResult>(flyUntilHit(SimulatedArrow(level.toAgent(), start, east)))
    }

    @Test
    fun `it leaves a bow as fast as the game has it`() {
        for (ticks in 0..30) {
            val power = BowItem.getPowerForTime(ticks)
            assertEquals(if (power < 0.1f) null else power * 3.0, SimulatedArrow.speedAfterDraw(ticks), "after $ticks")
        }
    }

    @Test
    fun `it starts below the eyes, on old versions at the right hand`() {
        val expected = mapOf(Mechanics.MODERN to Vec3(0.5, 2.4, 0.5), Mechanics.V1_8 to Vec3(0.34, 2.4, 0.5))
        for ((mechanics, from) in expected) {
            val south = Vec3(0.0, -0.3, 1.0)
            assertEquals(0.0, SimulatedArrow.startOf(start, south, mechanics).distanceTo(from), 1.0E-9, "$mechanics")
        }
    }

    @Test
    fun `it hits further beside a box the longer it has flown, on old versions at once`() {
        val entity = TestLevel(walled()).player(TestWorld.feet(6, 1, 0))
        for (ticks in 0..12) {
            entity.tickCount = ticks
            val margin = ProjectileUtil.computeMargin(entity).toDouble()
            assertEquals(margin, SimulatedArrow.margin(ticks.toDouble(), Mechanics.MODERN), 1.0E-6, "after $ticks")
            assertEquals(0.3, SimulatedArrow.margin(ticks.toDouble(), Mechanics.V1_8))
        }
    }

    private companion object {
        const val MAX_TICKS = 20

        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }
}
