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
import net.ccbluex.agent.simulation.MotionTraits
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.floor

/**
 * How fast a player goes on and which keys it holds, from nothing but where it was.
 *
 * @agent claude-opus-5-6
 */
class MomentumTest {

    private companion object {
        val FORWARD = Vec3(1.0, 0.0, 0.0)
        val ASIDE = Vec3(0.0, 0.0, -0.8)
    }

    private fun sample(tick: Int, pos: Vec3, traits: MotionTraits = MotionTraits.DEFAULT) = Sample(
        tick = tick, pos = pos, yRot = -90f, xRot = 0f, flags = if (pos.y > 0.0) 0 else Sample.ON_GROUND,
        traits = traits,
    )

    private fun momentum(vararg samples: Sample): Momentum =
        samples.asList().zipWithNext().fold(Momentum()) { momentum, (from, to) -> momentum.after(from, to) }

    /**
     * Where a player is who holds [keysAt] on the ground, as the server sends it every [every] ticks.
     */
    private fun walk(
        ticks: Int,
        every: Int = 1,
        traits: MotionTraits = MotionTraits.DEFAULT,
        keysAt: (Int) -> Vec3,
    ): Array<Sample> {
        var pos = Vec3.ZERO
        var delta = Vec3.ZERO
        val samples = arrayListOf(sample(0, pos, traits))
        for (tick in 1..ticks) {
            delta = delta.scale(Momentum.drag(true)).add(keysAt(tick).scale(Momentum.push(true, traits)))
            pos = pos.add(delta)
            if (tick % every == 0) samples += sample(tick, pos, traits)
        }
        return samples.toTypedArray()
    }

    @Test
    fun `the keys a player holds are known from its steps, however late they come`() {
        for (every in 1..3) {
            val momentum = momentum(*walk(ticks = 30, every) { FORWARD })
            assertEquals(0.0, momentum.keys.distanceTo(FORWARD), 1.0E-3, "every $every ticks")
            assertEquals(0.2806, momentum.delta.x, 1.0E-3, "every $every ticks")
        }
    }

    private fun rounded(sample: Sample) =
        sample(sample.tick, Vec3(floor(sample.pos.x * 32.0) / 32.0, 0.0, 0.0))

    @Test
    fun `what the server sends after a rest took two ticks`() {
        val momentum = momentum(rounded(sample(-10, Vec3.ZERO)), rounded(walk(ticks = 2) { FORWARD }.last()))
        assertEquals(0.19, momentum.delta.x, 0.02)
    }

    @Test
    fun `a position the network held back does not slow a player down`() {
        val samples = walk(ticks = 30, every = 2) { FORWARD }.map { rounded(it) }
        val late = samples.last().let { sample(it.tick + 1, it.pos) }
        val next = rounded(walk(ticks = 32) { FORWARD }.last())
        assertEquals(0.28, momentum(*(samples.dropLast(1) + late).toTypedArray()).delta.x, 0.02)
        assertEquals(0.28, momentum(*(samples.dropLast(1) + late + next).toTypedArray()).delta.x, 0.02)
    }

    @Test
    fun `other keys are known as soon as they move the player`() {
        val momentum = momentum(*walk(ticks = 21) { if (it <= 20) FORWARD else ASIDE })
        assertEquals(0.0, momentum.keys.distanceTo(ASIDE), 1.0E-3)
        assertTrue(momentum.delta.x > 0.1, "slides on by ${momentum.delta}")
    }

    @Test
    fun `no key throws a player back`() {
        val samples = walk(ticks = 10) { FORWARD }
        val hit = samples + sample(11, samples.last().pos.add(-0.5, 0.0, 0.0))
        val momentum = momentum(*hit)
        assertEquals(0.0, momentum.keys.distanceTo(FORWARD), 1.0E-3)
        assertTrue(momentum.delta.x < -0.4, "goes on by ${momentum.delta}")
    }

    @Test
    fun `a jump and a fall are known however late their packets come`() {
        val heights = arrayListOf(0.0)
        val speeds = arrayListOf(MotionTraits.DEFAULT.jumpPower)
        repeat(12) {
            heights += heights.last() + speeds.last()
            speeds += MotionTraits.DEFAULT.fall(speeds.last())
        }
        fun at(tick: Int, height: Int) = sample(tick, Vec3(0.28 * tick, heights[height], 0.0))
        for (gap in 1..3) {
            assertEquals(speeds[gap], momentum(at(8, 0), at(9, 0), at(9 + gap, gap)).delta.y, 1.0E-6)
            assertEquals(speeds[9 + gap], momentum(at(8, 8), at(9, 9), at(9 + gap, 9 + gap)).delta.y, 1.0E-6)
        }
    }

    @Test
    fun `who runs down a small step does not fall`() {
        fun down(from: Double, to: Double) = momentum(sample(8, Vec3(2.2, from, 0.0)), sample(9, Vec3(2.5, to, 0.0)))
        assertEquals(0.0, down(from = 0.03, to = 0.0).delta.y)
        assertTrue(down(from = 0.53, to = 0.5).delta.y < -0.05)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `the keys of a player twice as fast push it twice as much`() {
        val fast = MotionTraits.DEFAULT.copy(walkingSpeed = 0.2f)
        val momentum = momentum(*walk(ticks = 30, traits = fast) { FORWARD })
        assertEquals(0.0, momentum.keys.distanceTo(FORWARD), 1.0E-3)
        assertEquals(0.5612, momentum.delta.x, 1.0E-3)
    }
}
