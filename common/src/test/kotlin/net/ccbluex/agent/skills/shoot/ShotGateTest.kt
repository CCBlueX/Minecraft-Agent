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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.world.Mechanics
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertNotNull

/**
 * When a drawn bow is let go at a player who stands 20 blocks away.
 */
class ShotGateTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val TICK = 10
    }

    private val target = UUID.randomUUID()
    private val gate = ShotGate()
    private val solution = solution(TestWorld.flat())

    private fun solution(world: TestWorld): Solution {
        val shooter = TestLevel(world).player(TestWorld.feet(0, 1, 0)).toAgent()
        val eye = shooter.eyePosition
        val standing = Movement().apply { pos = TestWorld.feet(0, 1, 20) }.kinematics()
        val prediction = PlayerPrediction.of(shooter.level(), null, standing, eye)
        val points = AimPoints.of(prediction, eye, Mechanics.MODERN)
        val launch = Launch(shooter.level(), shooter, eye, source = eye.subtract(0.0, 0.1, 0.0), speed = 3.0)
        return assertNotNull(OwnOdds(points, lead = 0.0).solve(launch, Clearance.ANY))
    }

    private fun turned(degrees: Float) = ViewRotation(solution.rotation.yRot + degrees, solution.rotation.xRot)

    private fun expect(ahead: Int, rotation: ViewRotation) = gate.expect(target, TICK - ahead, ahead, rotation)

    private fun isOpen(
        solution: Solution = this.solution,
        view: ViewRotation = solution.rotation,
        overdrawnTicks: Int = 0,
    ) = gate.isOpen(target, TICK, solution, view, overdrawnTicks)

    @Test
    fun `an aim that stayed the same is shot at once`() {
        expect(ahead = 2, solution.rotation)
        expect(ahead = 1, solution.rotation)
        assertTrue(isOpen())
    }

    @Test
    fun `an aim that keeps changing is held back`() {
        expect(ahead = 2, turned(degrees = 3f))
        expect(ahead = 1, solution.rotation)
        assertFalse(isOpen())
        expect(ahead = 2, solution.rotation)
        expect(ahead = 1, turned(degrees = 3f))
        assertFalse(isOpen())
    }

    @Test
    fun `without an earlier aim it waits two ticks`() {
        assertEquals(listOf(false, false, true), (0..2).map { isOpen(overdrawnTicks = it) })
    }

    @Test
    fun `what was expected for another player or tick does not count`() {
        gate.expect(UUID.randomUUID(), TICK - 2, ahead = 2, solution.rotation)
        gate.expect(target, TICK - 3, ahead = 2, solution.rotation)
        assertFalse(isOpen())
    }

    @Test
    fun `a view that misses does not shoot`() {
        expect(ahead = 2, solution.rotation)
        assertTrue(isOpen(view = turned(degrees = 0.2f)))
        assertFalse(isOpen(view = turned(degrees = 2f)))
        assertFalse(isOpen(view = turned(degrees = 2f), overdrawnTicks = 20))
    }

    @Test
    fun `nothing is shot into a wall`() {
        expect(ahead = 2, solution.rotation)
        assertFalse(isOpen(solution(TestWorld.flat().fill(-3, 1, 10, 3, 9, 10)), overdrawnTicks = 20))
    }

    @Test
    fun `a bow held for longer is content with less, one far away with little less`() {
        fun required(distance: Double) = listOf(0, 5, 12).map { ShotGate.requiredHitChance(distance, it) }
        for (distance in listOf(10.0, 20.0, 30.0, 40.0, 48.0)) {
            assertEquals(required(distance).sortedDescending(), required(distance))
        }
        assertTrue(required(48.0).last() > required(20.0).last() + 0.25)
        assertEquals(0.0, ShotGate.requiredHitChance(5.0, overdrawnTicks = 0))
    }
}
