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
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.skills.shoot.HitMap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertNotNull

/**
 * Where players are expected some ticks ahead, by how they move. The floor's top is at y 0.
 *
 * From LiquidBounce: [AutoBowMotionPredictorTest.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/test/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionPredictorTest.kt#L43-L410)
 *
 * @agent claude-opus-5-6
 */
class PlayerPredictionTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun hitChance(ticks: Double, movement: Movement): Double {
        val places = movement.prediction(ground()).placesAfter(ticks)
        val hitMap = HitMap(Vec3(0.0, 0.0, 1.0), places, height = 1.8, HALF_WIDTH, margin = 0.3, spread = 0.0)
        return hitMap.hitChance(assertNotNull(hitMap.bestPoint()))
    }

    @Test
    fun `who stands is expected where it stands`() {
        val feet = Vec3(3.5, 0.0, 4.5)
        val standing = Movement().apply { pos = feet }
        assertEquals(0.0, standing.positionAfter(15.0).distanceTo(feet), 1.0E-3)
        assertTrue(hitChance(15.0, standing) > 0.7)
    }

    @Test
    fun `who has stood for long is likelier to stay`() {
        fun hitChance(stillTicks: Int) = hitChance(20.0, Movement().apply { this.stillTicks = stillTicks })
        assertTrue(hitChance(stillTicks = 30) > hitChance(stillTicks = 4) + 0.08)
    }

    @Test
    fun `who stands next to an enemy is likely to move`() {
        val fighting = Movement().apply { opponentDistance = 3.0 }
        assertTrue(hitChance(12.0, fighting) < hitChance(12.0, Movement()) - 0.2)
    }

    @Test
    fun `who does not move stands, on the ground or not, unless it falls`() {
        fun later(fall: Double) = Movement().apply {
            pos = Vec3(0.5, 0.4, 0.5)
            delta = Vec3(0.0, fall, 0.0)
            flags = 0
        }.positionAfter(6.0)
        assertEquals(0.4, later(fall = 0.0).y, 1.0E-3)
        assertEquals(0.0, later(fall = -0.1).y, 0.1)
    }

    @Test
    fun `a runner goes on the way it runs`() {
        val later = Movement.runner().positionAfter(6.0)
        assertTrue(later.x in 1.6..2.3, "runs to $later")
        assertTrue(abs(later.z - 0.5) < 0.2, "runs to $later")
        assertTrue(later.y in -0.05..0.45, "runs to $later")
    }

    @Test
    fun `a runner turns to where it looks`() {
        val turning = Movement.runner().apply { yRot = -45f }.positionAfter(6.0)
        assertTrue(turning.z > 0.7, "runs to $turning")
    }

    @Test
    fun `a view that never turns says nothing about the way`() {
        fun running(isFrozen: Boolean) = Movement.runner().apply {
            yRot = 90f
            isViewFrozen = isFrozen
        }.positionAfter(12.0)
        assertEquals(Movement.runner().positionAfter(12.0).x, running(isFrozen = true).x, 0.1)
        assertTrue(running(isFrozen = false).x < running(isFrozen = true).x - 0.3)
    }

    @Test
    fun `who turns goes on turning that way`() {
        fun turning(degrees: Float) = Movement.runner().apply { turn = degrees }.positionAfter(6.0)
        assertTrue(turning(degrees = 30f).z > 0.65, "gets to ${turning(degrees = 30f)}")
        assertTrue(turning(degrees = -30f).z < 0.35, "gets to ${turning(degrees = -30f)}")
    }

    @Test
    fun `who builds a bridge backwards goes on as fast as in the last second`() {
        val later = Movement().apply {
            delta = Vec3(0.2, 0.0, 0.0)
            average = Vec3(0.12, 0.0, 0.0)
            yRot = 90f
            xRot = 78f
        }.positionAfter(15.0)
        assertEquals(0.5 + 15 * 0.12, later.x, 0.2)
    }

    @Test
    fun `who runs to and fro is led less than who runs on`() {
        val strafing = Movement.runner().apply { average = Vec3.ZERO }.positionAfter(12.0)
        val running = Movement.runner().positionAfter(12.0)
        assertTrue(strafing.x < running.x - 0.3, "$strafing against $running")
    }

    @Test
    fun `knockback ends soon`() {
        val later = Movement().apply {
            delta = Vec3(0.0, 0.0, -0.32)
            keys = Vec3.ZERO
        }.positionAfter(12.0)
        assertTrue(later.z > -1.0, "slides to $later")
    }

    @Test
    fun `who jumped before is likely to jump on`() {
        fun hops(jumps: Int) = Mode.of(Movement.runner().apply { this.jumps = jumps }.kinematics())
            .filter { it.hops }.sumOf { it.weight }
        assertTrue(hops(jumps = 3) > hops(jumps = 0) + 0.15)
    }
}
