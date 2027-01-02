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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.entity.LivingEntity
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertNotNull

/**
 * Where who runs to the east and keeps its keys gets to, by the blocks in its way.
 *
 * @agent claude-opus-5-6
 */
class RolloutTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun roll(
        world: TestWorld = ground(),
        hops: Boolean = false,
        configure: Movement.() -> Unit = {},
    ): Trajectory {
        val kinematics = Movement.runner().apply(configure).kinematics()
        return Rollout(Ground(TestLevel(world).toAgent(), null), kinematics, Mode(weight = 1.0, hops = hops)).run()
    }

    @Test
    fun `who keeps its keys keeps its speed`() {
        assertEquals(0.5 + 10 * 0.28, roll().positionAt(10.0).x, 0.02)
    }

    @Test
    fun `who starts to run gets faster`() {
        val starting = roll {
            delta = Vec3(0.13, 0.0, 0.0)
            keys = Vec3(1.0, 0.0, 0.0)
        }
        assertTrue(starting.positionAt(10.0).x > 0.5 + 10 * 0.24)
    }

    @Test
    fun `who lets go of the keys slides over ice as far as in the game`() {
        val level = TestLevel(ground().fill(-20, -1, -20, 20, -1, 20, Blocks.ICE.defaultBlockState()))
        val shooter = level.player(TestWorld.feet(0, 0, -20)).toAgent()
        val player = level.player(TestWorld.feet(-10, 0, 0), yRot = -90f)
        val simulation = SimulatedPlayer.fromPlayer(player, SimulatedInput(Input.EMPTY), continuesTick = false)
        val trails = Trails()
        fun move(tick: Int) {
            simulation.input = SimulatedInput(Input(tick <= 40, false, false, false, false, false, tick <= 40))
            simulation.tick()
            player.setPos(simulation.position())
            trails.record(listOf(player.toAgent()), tick)
        }
        for (tick in 1..50) move(tick)
        val kinematics = assertNotNull(trails.kinematics(player.toAgent(), shooter, Teams.BY_ARMOR_COLOR))
        val trajectory = Rollout(Ground(level.toAgent(), player.toAgent()), kinematics, Mode(weight = 1.0)).run()
        val start = player.x
        for (tick in 51..60) move(tick)
        assertTrue(player.x > start + 0.4, "slides by ${player.x - start}")
        assertEquals(player.x, trajectory.positionAt(10.0).x, 0.05)
    }

    @Test
    fun `a jump rises and lands`() {
        val jump = roll {
            pos = Vec3(0.5, 0.42, 0.5)
            delta = Vec3(0.26, Momentum.fall(LivingEntity.BASE_JUMP_POWER.toDouble()), 0.0)
            flags = Sample.SPRINTING
        }
        assertTrue(jump.positionAt(5.0).y > 0.95)
        assertEquals(0.0, jump.positionAt(12.0).y, 0.05)
    }

    @Test
    fun `who sprints and jumps gets further than who only runs`() {
        val jumping = roll(hops = true).positionAt(22.0)
        assertTrue(jumping.x > roll().positionAt(22.0).x + 0.5, "gets to $jumping")
    }

    @Test
    fun `a wall is slid along, not run through`() {
        val later = roll(ground().fill(2, 0, -10, 2, 1, 10)) {
            delta = Vec3(0.2, 0.0, 0.2)
            yRot = -45f
        }.positionAt(14.0)
        assertTrue(later.x < 1.85, "slides to $later")
        assertTrue(later.z > 2.0, "slides to $later")
    }

    @Test
    fun `who jumps against a wall slides along it`() {
        val later = roll(ground().fill(2, 0, -20, 2, 4, 20)) {
            pos = Vec3(1.2, 0.42, 0.5)
            delta = Vec3(0.2, 0.33, 0.2)
            yRot = -45f
            flags = Sample.SPRINTING
        }.positionAt(8.0)
        assertTrue(later.x < 1.75, "gets to $later")
        assertTrue(later.z > 1.5, "gets to $later")
    }

    @Test
    fun `a wall makes it turn aside`() {
        val later = roll(ground().fill(3, 0, -10, 3, 1, 10)) { yRot = -70f }.positionAt(22.0)
        assertTrue(later.z > 1.8, "gets to $later")
    }

    @Test
    fun `slabs are stepped up`() {
        val slabs = ground().fill(2, 0, -5, 12, 0, 5, Blocks.SMOOTH_STONE_SLAB.defaultBlockState())
        val later = roll(slabs).positionAt(10.0)
        assertTrue(later.x > 2.5, "steps to $later")
        assertTrue(later.y in 0.45..0.78, "steps to $later")
    }

    @Test
    fun `a block is jumped on, by who walks slowly too`() {
        for ((x, speed) in listOf(0.5 to 0.28, 1.2 to 0.1)) {
            val later = roll(ground().fill(2, 0, -5, 12, 0, 5)) {
                pos = Vec3(x, 0.0, 0.5)
                delta = Vec3(speed, 0.0, 0.0)
            }.positionAt(12.0)
            assertTrue(later.y > 0.8, "gets to $later")
        }
    }

    @Test
    fun `a ceiling ends a jump`() {
        val jump = roll(ground().fill(-20, 2, -20, 20, 2, 20), hops = true) {
            pos = Vec3(0.5, 0.1, 0.5)
            delta = Vec3(0.28, 0.33, 0.0)
            flags = Sample.SPRINTING
        }
        assertTrue((0..12).all { jump.positionAt(it.toDouble()).y < 0.35 })
    }

    @Test
    fun `a bridge over the void is followed round its corner`() {
        val bridge = TestWorld().fill(0, -1, 0, 3, -1, 0).fill(3, -1, 0, 3, -1, 10)
        val later = roll(bridge) {
            pos = Vec3(1.5, 0.0, 0.5)
            yRot = -45f
        }.positionAt(16.0)
        assertTrue(later.x < 4.5, "goes to $later")
        assertTrue(later.z > 1.5, "goes to $later")
    }

    @Test
    fun `an edge two blocks high is run off`() {
        val later = roll(TestWorld().fill(-20, -1, -20, 2, -1, 20).fill(3, -3, -20, 20, -3, 20)).positionAt(22.0)
        assertTrue(later.y < -1.5, "gets to $later")
    }

    @Test
    fun `who gets to an edge goes on along it`() {
        val later = roll(TestWorld().fill(-20, -1, 0, 20, -1, 20)) {
            pos = Vec3(0.5, 0.0, -0.2)
            delta = Vec3(0.14, 0.0, -0.1)
        }.positionAt(22.0)
        assertTrue(later.x > 2.5, "gets to $later")
        assertEquals(0.0, later.y, 0.2)
    }

    @Test
    fun `a gap is leapt over at a run`() {
        val islands = TestWorld().fill(-10, -1, -5, 0, -1, 5).fill(4, -1, -5, 14, -1, 5)
        val later = roll(islands) { pos = Vec3(1.2, 0.0, 0.5) }.positionAt(14.0)
        assertTrue(later.x > 3.7, "gets to $later")
        assertTrue(later.y > -0.5, "gets to $later")
    }

    @Test
    fun `the middle of a bridge one wide is kept to`() {
        val later = roll(TestWorld().fill(-8, -1, 0, 20, -1, 0)) { pos = Vec3(0.5, 0.0, 0.68) }.positionAt(10.0)
        assertEquals(0.5, later.z, 0.05)
    }

    @Test
    fun `who builds a bridge backwards goes on beyond its end`() {
        val later = roll(TestWorld().fill(-8, -1, 0, 0, -1, 0)) {
            pos = Vec3(0.2, 0.0, 0.5)
            delta = Vec3(0.15, 0.0, 0.0)
            yRot = 90f
            xRot = 75f
            flags = Sample.ON_GROUND
            isBuilding = true
        }.positionAt(15.0)
        assertTrue(later.x > 1.2, "gets to $later")
    }

    @Test
    fun `who falls next to an island falls on`() {
        val later = roll(TestWorld().fill(-3, -1, -3, 1, -1, 3)) {
            pos = Vec3(2.6, -0.45, 0.5)
            delta = Vec3(0.1, -0.4, 0.0)
            flags = 0
        }.positionAt(12.0)
        assertTrue(later.y < -8.0, "gets to $later")
    }

    @Test
    fun `who jumps beside an island gets back onto it`() {
        val back = roll(TestWorld().fill(-3, -1, -3, 1, -1, 3)) {
            pos = Vec3(2.4, 0.3, 0.5)
            delta = Vec3(0.02, -0.1, 0.0)
            flags = 0
        }
        assertEquals(0.0, back.positionAt(8.0).y, 0.3)
    }

    @Test
    fun `who swims or climbs neither falls nor runs off`() {
        val later = roll(TestWorld()) {
            pos = Vec3(0.5, 5.0, 0.5)
            delta = Vec3(0.10, 0.0, 0.0)
            flags = Sample.SLOWED
        }.positionAt(12.0)
        assertTrue(abs(later.y - 5.0) < 0.1)
    }

    @Test
    fun `who sinks in water is soon slow`() {
        val later = roll {
            pos = Vec3(0.5, 5.0, 0.5)
            delta = Vec3(0.1, -0.2, 0.0)
            flags = Sample.SLOWED
        }.positionAt(25.0)
        assertEquals(1.1, later.x, 0.1)
        assertEquals(3.8, later.y, 0.2)
    }
}
