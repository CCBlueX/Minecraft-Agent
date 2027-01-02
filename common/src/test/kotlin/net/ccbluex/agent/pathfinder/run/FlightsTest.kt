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
package net.ccbluex.agent.pathfinder.run

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
internal class FlightsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val FLAT_JUMP = 12
        private const val EAST = -90f
    }

    @ParameterizedTest
    @CsvSource(
        "stone, 0.055", "stone, 0.085", "stone, 0.1", "packed_ice, 0.1", "blue_ice, 0.1", "stone, 0.14",
        "packed_ice, 0.14", "stone, 0.2",
    )
    fun `sprint jumps get on as fast as the game moves them`(name: String, walkingSpeed: Float) {
        val traits = MotionTraits(walkingSpeed, MotionTraits.DEFAULT.jumpStrength, jumpBoostPower = 0f)
        val block = Blocks::class.java.getField(name.uppercase()).get(null) as Block
        val world = TestWorld().fill(0, 0, -1, 240, 0, 1, block.defaultBlockState())
        val motion = PlayerMotion(world.terrain(), traits)
        motion.reset(Vec3(0.5, 1.0, 0.5), PlayerMotion.RESTING, onGround = true)
        val places = List(FLAT_JUMP * 20) { tick ->
            motion.tick(EAST, 1, 0, jump = tick % FLAT_JUMP == 0, sprint = true)
            motion.x
        }

        val distance = places.last() - places[places.lastIndex - FLAT_JUMP]
        val pace = Flights(traits).pace(Flights.OPEN, block.friction)
        assertEquals(FLAT_JUMP / distance, pace, 0.03)
    }

    /**
     * @agent gemini-4-neon
     */
    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3])
    fun `drop air time matches falling off a ledge`(depth: Int) {
        val world = TestWorld().fill(0, depth, 0, 1, depth, 0).fill(2, 0, 0, 6, 0, 0)
        val motion = PlayerMotion(world.terrain())
        motion.reset(Vec3(2.35, depth + 1.0, 0.5), PlayerMotion.RESTING, onGround = false)
        var ticks = 0
        while (!motion.onGround && ticks < 40) {
            motion.tick(EAST, 1, 0, jump = false, sprint = true)
            ticks++
        }
        assertEquals(ticks, Flights(MotionTraits.DEFAULT).dropTicks(depth.toDouble()))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `bounce air time matches rebounding off a slime block`() {
        val world = TestWorld()
            .fill(0, 0, 0, 2, 0, 0, Blocks.SLIME_BLOCK.defaultBlockState())
            .fill(3, 3, 0, 7, 3, 0)
        val motion = PlayerMotion(world.terrain())
        motion.reset(Vec3(1.5, 8.0, 0.5), Vec3.ZERO, onGround = false)
        while (!motion.onGround) {
            motion.tick(EAST, 0, 0, jump = false, sprint = false)
        }
        val launchSpeed = motion.deltaY
        assertTrue(launchSpeed > 0.7, "Expected upward slime rebound, got $launchSpeed")
        var ticks = 0
        while (ticks < 40) {
            motion.tick(EAST, 1, 0, jump = false, sprint = true)
            ticks++
            if (motion.onGround && motion.y >= 4.0 - 1.0E-4) break
        }
        assertEquals(ticks, Flights(MotionTraits.DEFAULT).bounceTicks(launchSpeed, rise = 3.0, room = Flights.OPEN))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `ice headhitter boost extends jump reach beyond steady packed ice`() {
        val flights = Flights(MotionTraits.DEFAULT)
        val friction = Blocks.PACKED_ICE.friction
        val plain = flights.jump(distance = 8.2, rise = 0.0, room = Flights.OPEN, friction = friction, boosted = false)
        val boosted = flights.jump(distance = 8.2, rise = 0.0, room = Flights.OPEN, friction = friction, boosted = true)
        assertTrue(plain.isInfinite(), "Expected unboosted 8.2-block flat ice jump to be out of steady reach")
        assertTrue(boosted.isFinite(), "Expected boosted ice jump to be reachable, got $boosted")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a bounce gets no higher than its fall allows`() {
        val flights = Flights(MotionTraits.DEFAULT)
        assertTrue(flights.canBounce(fall = 20.0, rise = 6.0, restitution = 0.75f))
        assertFalse(flights.canBounce(fall = 1.25, rise = 6.0, restitution = 0.75f))
    }

    @ParameterizedTest
    @ValueSource(floats = [0.04f, 0.1f, 0.2f])
    fun `a run off an edge gets as far as the game moves one that lands from a hop`(walkingSpeed: Float) {
        val traits = MotionTraits(walkingSpeed, MotionTraits.DEFAULT.jumpStrength, jumpBoostPower = 0f)
        val terrain = TestWorld().fill(0, 7, 0, 40, 7, 0).fill(41, 0, 0, 80, 0, 0).terrain()
        val drops = (0..400).mapNotNull { start ->
            val motion = PlayerMotion(terrain, traits)
            motion.reset(Vec3(0.5 + start * 0.05, 8.0, 0.5), PlayerMotion.RESTING, onGround = true)
            var edge = 0.0
            var hops = true
            while (motion.y > 1.0) {
                if (motion.onGround) {
                    edge = motion.x
                    hops = motion.x < 38.0
                }
                motion.tick(EAST, 1, 0, jump = motion.onGround && hops, sprint = true)
            }
            (motion.x - edge).takeUnless { hops }
        }

        val flights = Flights(traits)
        val reach = generateSequence(2.1) { it + 0.01 }.takeWhile { flights.drop(it, fall = 7.0).isFinite() }.last()
        assertEquals(drops.max(), reach - 2.1, 0.2)
    }
}
