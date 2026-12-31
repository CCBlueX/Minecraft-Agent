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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull

/**
 * What the last ticks of a player say about the way it moves.
 */
class TrailTest {

    private fun trail(
        ticks: Int,
        yRot: (Int) -> Float = { 0f },
        onGround: (Int) -> Boolean = { true },
        pos: (Int) -> Vec3 = { Vec3.ZERO },
    ) = Trail().apply {
        for (tick in 0 until ticks) {
            val flags = if (onGround(tick)) Sample.ON_GROUND else 0
            add(Sample(tick = tick, pos = pos(tick), yRot = Mth.wrapDegrees(yRot(tick)), xRot = 0f, flags = flags))
        }
    }

    @Test
    fun `a view turns as fast as in the last ticks`() {
        val turning = trail(ticks = 10, yRot = { 150f + 10f * it })
        assertEquals(10.0, turning.turnRate, 1.0E-4)
        assertEquals(40.0, turning.recentTurn, 1.0E-4)
        val stopped = trail(ticks = 10, yRot = { 150f + 10f * minOf(it, 7) })
        assertEquals(2.5, stopped.turnRate, 1.0E-4)
        assertEquals(20.0, stopped.recentTurn, 1.0E-4)
    }

    @Test
    fun `the average is over ten ticks, the recent velocity over three`() {
        val faster = trail(ticks = 11) { Vec3(0.2 * it + 0.1 * maxOf(0, it - 7), 0.0, -0.1 * it) }
        val average = assertNotNull(faster.averageVelocity())
        assertEquals(0.23, average.x, 1.0E-9)
        assertEquals(-0.1, average.z, 1.0E-9)
        assertEquals(0.3, faster.recentVelocity().x, 1.0E-9)
        assertEquals(-0.1, faster.recentVelocity().z, 1.0E-9)
        assertNull(trail(ticks = 10) { Vec3(0.2 * it, 0.0, 0.0) }.averageVelocity())
    }

    @Test
    fun `nobody runs a block a tick`() {
        assertEquals(Vec3.ZERO, trail(ticks = 11) { Vec3(it.toDouble(), 0.0, 0.0) }.recentVelocity())
    }

    @Test
    fun `who builds itself up climbs`() {
        val climbing = trail(ticks = 12) { Vec3(0.0, 0.1 * it, 0.0) }
        assertEquals(0.1, climbing.climbRate(), 1.0E-9)
        assertEquals(0.4, climbing.recentRise(), 1.0E-9)
        assertEquals(0.0, trail(ticks = 11) { Vec3(0.0, 0.1 * it, 0.0) }.climbRate())
    }

    @Test
    fun `who jumped a while ago is on the ground again`() {
        assertEquals(0.25, trail(ticks = 60, onGround = { it >= 30 }).airShare(), 1.0E-9)
        assertEquals(0.0, trail(ticks = 80, onGround = { it >= 30 }).airShare(), 1.0E-9)
    }
}
