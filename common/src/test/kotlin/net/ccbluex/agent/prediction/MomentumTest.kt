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
import net.ccbluex.agent.simulation.PlayerMotion.Companion.PLAIN_FRICTION
import net.ccbluex.agent.world.entity.LivingEntity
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
        const val ICE_FRICTION = 0.98f
    }

    private fun sample(
        tick: Int,
        pos: Vec3,
        friction: Float = PLAIN_FRICTION,
        flags: Int = if (pos.y > 0.0) 0 else Sample.ON_GROUND,
        updateInterval: Int = 2,
    ) = Sample(
        tick = tick,
        pos = pos,
        yRot = -90f,
        xRot = 0f,
        flags = flags,
        friction = friction,
        updateInterval = updateInterval,
    )

    private fun momentum(vararg samples: Sample): Momentum =
        samples.asList().zipWithNext().fold(Momentum()) { momentum, (from, to) -> momentum.after(from, to) }

    /**
     * Where a player is who holds [keysAt] on ground of this [friction], as the server sends it every [every] ticks.
     */
    private fun walk(
        ticks: Int,
        every: Int = 1,
        friction: Float = PLAIN_FRICTION,
        keysAt: (Int) -> Vec3,
    ): Array<Sample> {
        var pos = Vec3.ZERO
        var delta = Vec3.ZERO
        val samples = arrayListOf(sample(0, pos, friction))
        for (tick in 1..ticks) {
            delta = delta.scale(Momentum.drag(onGround = true, friction))
                .add(keysAt(tick).scale(Momentum.push(onGround = true, friction)))
            pos = pos.add(delta)
            if (tick % every == 0) samples += sample(tick, pos, friction)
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

    @Test
    fun `who slides over ice holds no keys`() {
        val momentum = momentum(*walk(ticks = 50, friction = ICE_FRICTION) { if (it <= 40) FORWARD else Vec3.ZERO })
        assertEquals(0.0, momentum.keys.length(), 1.0E-3)
        assertTrue(momentum.delta.x > 0.08, "slides on by ${momentum.delta}")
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
    fun `what the server sends after a rest took as long as it waits between two packets`() {
        val flags = Sample.ON_GROUND or Sample.CLIENT_SIDE
        val rest = sample(-10, Vec3.ZERO, flags = flags, updateInterval = 3)
        val next = sample(3, walk(ticks = 3) { FORWARD }.last().pos, flags = flags, updateInterval = 3)
        assertEquals(0.235, momentum(rest, next).delta.x, 0.02)
    }

    @Test
    fun `a jump and a fall are known however late their packets come`() {
        val heights = arrayListOf(0.0)
        val speeds = arrayListOf(LivingEntity.BASE_JUMP_POWER.toDouble())
        repeat(12) {
            heights += heights.last() + speeds.last()
            speeds += Momentum.fall(speeds.last())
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
     * @agent gemini-4-neon
     */
    @Test
    fun `a jump or fall after a pause counts the ticks it moved, not the pause`() {
        val jump = LivingEntity.BASE_JUMP_POWER.toDouble()
        val afterOne = Momentum.fall(jump)
        val afterTwo = Momentum.fall(afterOne)
        val oneTickJump = momentum(sample(-10, Vec3.ZERO), sample(1, Vec3(0.1274, jump, 0.0)))
        assertEquals(afterOne, oneTickJump.delta.y, 1.0E-6)

        val twoTickJump = momentum(
            sample(-10, Vec3.ZERO),
            sample(2, Vec3(0.3125, jump + afterOne, 0.0)),
        )
        assertEquals(afterTwo, twoTickJump.delta.y, 1.0E-6)

        val firstFall = Momentum.fall(0.0)
        val oneTickFall = momentum(sample(-10, Vec3(0.0, 2.0, 0.0)), sample(1, Vec3(0.1274, 2.0 + firstFall, 0.0)))
        assertEquals(Momentum.fall(firstFall), oneTickFall.delta.y, 1.0E-6)
    }
}
