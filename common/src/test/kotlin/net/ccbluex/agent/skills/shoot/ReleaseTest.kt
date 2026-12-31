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

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.Velocity
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertNotNull

/**
 * When a drawn bow is let go at a player, who stands 20 blocks away unless told otherwise.
 */
class ReleaseTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val TICK = 10
    }

    private val target = UUID.randomUUID()
    private val release = Release()
    private val aim = aim()

    private fun aim(
        world: TestWorld = TestWorld.flat(),
        distance: Int = 20,
        movement: Movement = Movement(),
    ): Aim {
        val launch = launch(world)
        movement.pos = TestWorld.feet(0, 1, distance)
        val odds = OwnOdds(movement.aimPoints(world, launch.eye), lead = 0.0)
        return assertNotNull(odds.aim(launch, Clearance.ANY))
    }

    private fun turned(degrees: Float) = ViewRotation(aim.rotation.yRot + degrees, aim.rotation.xRot)

    private fun expect(ahead: Int, rotation: ViewRotation) = release.expect(target, TICK - ahead, ahead, rotation)

    private fun isDue(
        aim: Aim = this.aim,
        view: ViewRotation = aim.rotation,
        overdrawnTicks: Int = 0,
    ) = release.isDue(target, TICK, aim, view, overdrawnTicks)

    /**
     * Whether it is let go once [aim] stayed the same for two ticks.
     */
    private fun isDueWhenSteady(aim: Aim): Boolean {
        expect(ahead = 2, aim.rotation)
        expect(ahead = 1, aim.rotation)
        return isDue(aim)
    }

    @Test
    fun `an aim that stayed the same is shot at once`() {
        assertTrue(isDueWhenSteady(aim))
    }

    @Test
    fun `an unlikely hit is waited for`() {
        val jumper = Movement.runner().apply {
            jumps = 3
            airShare = 0.5
        }
        val jumping = aim(distance = 28, movement = jumper)
        val slow = aim(distance = 12, movement = Movement.runner().apply { velocity = Velocity(0.12, 0.0, 0.0) })
        assertFalse(isDueWhenSteady(jumping), "hits with ${jumping.hitChance}")
        assertTrue(release.isSteady(target, TICK, jumping, jumping.rotation, overdrawnTicks = 0))
        assertTrue(isDueWhenSteady(slow), "hits with ${slow.hitChance}")
    }

    @Test
    fun `an aim that keeps changing is held back`() {
        expect(ahead = 2, turned(degrees = 3f))
        expect(ahead = 1, aim.rotation)
        assertFalse(isDue())
        expect(ahead = 2, aim.rotation)
        expect(ahead = 1, turned(degrees = 3f))
        assertFalse(isDue())
    }

    @Test
    fun `without an earlier aim it waits two ticks`() {
        assertEquals(listOf(false, false, true), (0..2).map { isDue(overdrawnTicks = it) })
    }

    @Test
    fun `what was expected for another player or tick does not count`() {
        release.expect(UUID.randomUUID(), TICK - 2, ahead = 2, aim.rotation)
        release.expect(target, TICK - 3, ahead = 2, aim.rotation)
        assertFalse(isDue())
    }

    @Test
    fun `a view that misses does not shoot`() {
        expect(ahead = 2, aim.rotation)
        assertTrue(isDue(view = turned(degrees = 0.2f)))
        assertFalse(isDue(view = turned(degrees = 2f)))
        assertFalse(isDue(view = turned(degrees = 2f), overdrawnTicks = 20))
    }

    @Test
    fun `a view may be further off the longer the bow is drawn`() {
        expect(ahead = 2, aim.rotation)
        assertTrue(isDue(view = turned(degrees = 0.7f)))
        assertFalse(isDue(view = turned(degrees = 0.86f)))
        assertTrue(isDue(view = turned(degrees = 0.86f), overdrawnTicks = 3))
    }

    @Test
    fun `who is about to go out of sight is only shot at after a while`() {
        val wall = TestWorld.flat().fill(-20, 1, 12, 20, 1, 12)
            .fill(-20, 2, 12, 20, 2, 12, Blocks.STONE_SLAB.defaultBlockState())
        fun slow() = Movement.runner().apply { velocity = Velocity(0.12, 0.0, 0.0) }
        assertTrue(isDueWhenSteady(aim(distance = 24, movement = slow())))
        val hidden = aim(wall, distance = 24, movement = slow())
        assertFalse(isDueWhenSteady(hidden))
        assertFalse(isDue(hidden, overdrawnTicks = 5))
        assertTrue(isDue(hidden, overdrawnTicks = 6))
    }

    @Test
    fun `nothing is shot into a wall`() {
        expect(ahead = 2, aim.rotation)
        assertFalse(isDue(aim(TestWorld.flat().fill(-3, 1, 10, 3, 9, 10)), overdrawnTicks = 20))
    }

    @Test
    fun `a bow held for longer is content with less, one far away with little less`() {
        fun required(distance: Double) = listOf(0, 5, 12).map { Release.requiredHitChance(distance, it) }
        for (distance in listOf(10.0, 20.0, 30.0, 40.0, 48.0)) {
            assertEquals(required(distance).sortedDescending(), required(distance))
            assertTrue(required(distance)[1] < required(distance)[0])
        }
        assertTrue(required(48.0).last() > required(20.0).last() + 0.25)
        assertEquals(0.0, Release.requiredHitChance(5.0, overdrawnTicks = 0))
    }
}
