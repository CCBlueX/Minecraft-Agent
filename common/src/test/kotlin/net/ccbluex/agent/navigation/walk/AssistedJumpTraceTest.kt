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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ifNaN
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.course
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.pillar
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.quartz
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.rod
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.room
import net.ccbluex.agent.navigation.walk.AssistedJumpSupport.runCourse
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.JumpTargets
import net.ccbluex.agent.pathfinder.walk.Jumps
import net.ccbluex.agent.pathfinder.walk.LeapInput
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LadderBlock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Wall-around, hanging-pillar and traced-landing tests for [AssistedJump].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class AssistedJumpTraceTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val QUARTZ = Blocks.QUARTZ_PILLAR.defaultBlockState()
    }

    @Test
    fun `a jump around the end of a wall lands on the block behind it`() {
        val world = TestWorld().fill(1, 4, -4, 1, 13, 0)
        val course = listOf(pillar(world, 0, 10, 0), pillar(world, 3, 10, 0))

        assertEquals(course, runCourse(world, Vec3(0.5, 11.0625, 0.5), course))
    }

    @Test
    fun `a jump past an end rod under a hanging pillar goes beside it`() {
        val ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST.toMinecraft())
        val world = TestWorld().set(-124, 66, 9998, rod(Direction.DOWN)).fill(-124, 67, 9998, -124, 70, 9998, QUARTZ)
            .fill(-125, 67, 9998, -125, 70, 9998, ladder)
        val course = listOf(quartz(world, -122, 65, 9998), quartz(world, -125, 65, 9998))

        assertEquals(course, runCourse(world, TestWorld.feet(-122, 66, 9998), course))
    }

    @Test
    fun `a corner jump past a wall post on the diagonal goes around it`() {
        val world = TestWorld().set(-425, 113, 9997, Blocks.STONE_BRICK_WALL.defaultBlockState())
        val course = listOf(quartz(world, -424, 112, 9998), quartz(world, -426, 113, 9996))

        assertEquals(course, runCourse(world, TestWorld.feet(-424, 113, 9998), course))
    }

    @Test
    fun `a jump around a hanging pillar straight ahead goes beside it`() {
        val world = TestWorld().set(-553, 129, 10001, rod(Direction.DOWN))
            .fill(-553, 130, 10001, -553, 131, 10001, QUARTZ)
        val course = listOf(quartz(world, -553, 129, 9999), quartz(world, -553, 128, 10003))

        assertEquals(course, runCourse(world, TestWorld.feet(-553, 130, 9999), course))
    }

    @Test
    fun `the traced way of a jump is the way the player takes`() {
        val world = room(0).set(3, 19, 4, TestWorld.STONE).set(3, 20, 7, TestWorld.STONE)
        val terrain = world.terrain()
        val jumps = Jumps(terrain, walkAbilities(canParkour = true, riskyJumps = true), holdsYRot = true)
        val targets = JumpTargets(terrain)
        val assisted = AssistedJump()
        val state = PlayerMotion(terrain).apply {
            reset(TestWorld.feet(3, 20, 3).add(0.0, 0.0, 0.7), PlayerMotion.RESTING, onGround = true)
        }
        val held = LeapInput(1, 0, jump = false, sprint = true)

        assisted.tick(
            state = state,
            yRot = 0f,
            heading = 0f,
            keys = held,
            maxAngle = ASSISTED_MAX_ANGLE,
            jumps = jumps,
            targets = targets,
        )
        assisted.trace(
            state = state,
            yRot = 0f,
            heading = 0f,
            maxAngle = ASSISTED_MAX_ANGLE,
            jumps = jumps,
            targets = targets,
        )
        val target = checkNotNull(assisted.target) { "a jump is picked" }
        val path = ArrayList(assisted.arcs.first().path)
        val takeoff = assisted.arcs.first().takeoff
        assertTrue(takeoff >= 0, "the jump starts on the ground")

        var yRot = 0f
        var ground = state.position
        var lastGround = 0
        for (tick in 1..ASSISTED_MAX_JUMP_TICKS) {
            val keys = tickAssisted(assisted, state, yRot, held, jumps, targets)
            state.tick(yRot, keys.forward, keys.strafe, keys.jump, keys.sprint, keys.shift)
            if (state.onGround && tick > takeoff + 1) break
            if (state.onGround) {
                ground = state.position
                lastGround = tick
            }
            yRot = target.aim.subtract(state.position).yRot
        }

        assertEquals(takeoff, lastGround, "take-off tick")
        assertEquals(0.0, ground.distanceTo(path[takeoff]), 1.0E-6, "take-off spot")
        assertTrue(state.standsOn(3, 20, 7), "lands on the target, at ${state.position}")
        assertTrue(
            path.last().distanceTo(state.position) < ASSISTED_LANDING_TOLERANCE,
            "predicted landing ${path.last()}",
        )
    }

    private fun tickAssisted(
        assisted: AssistedJump,
        state: PlayerMotion,
        yRot: Float,
        held: LeapInput,
        jumps: Jumps,
        targets: JumpTargets,
    ): LeapInput = assisted.tick(
        state = state,
        yRot = yRot,
        heading = yRot,
        keys = held,
        maxAngle = ASSISTED_MAX_ANGLE,
        jumps = jumps,
        targets = targets,
    ) ?: held

    @Test
    fun `the traced landing of a jump is where the player comes down`() {
        val world = room(0).set(3, 19, 4, TestWorld.STONE).set(3, 20, 7, TestWorld.STONE)
        val (traced, landed) = tracedAndLanded(world, TestWorld.feet(3, 20, 4).add(0.0, 0.0, -0.3), heading = 0f)

        assertEquals(1, traced.size, "arcs")
        assertLandsAsTraced(traced, landed)
    }

    @Test
    fun `the traced landing on slime and the jump off its bounce are where the player comes down`() {
        val world = TestWorld().fill(-3, 6, 0, -1, 6, 0)
        course(world, BlockPos(0, 6, 0), BlockPos(4, 0, 0), BlockPos(8, 3, 0))
        world.set(4, 0, 0, Blocks.SLIME_BLOCK.defaultBlockState())
        val heading = Vec3(1.0, 0.0, 0.0).yRot
        val (traced, landed) = tracedAndLanded(world, TestWorld.feet(-2, 7, 0), heading)

        assertEquals(2, traced.size, "arcs")
        assertLandsAsTraced(traced, landed)
    }

    private fun tracedAndLanded(world: TestWorld, start: Vec3, heading: Float): Pair<List<Vec3>, List<Vec3>> {
        val terrain = world.terrain()
        val jumps = Jumps(terrain, walkAbilities(canParkour = true, riskyJumps = true), holdsYRot = true)
        val targets = JumpTargets(terrain)
        val assisted = AssistedJump()
        val state = PlayerMotion(terrain).apply { reset(start, PlayerMotion.RESTING, onGround = true) }
        val held = LeapInput(1, 0, jump = false, sprint = true)
        var traced = emptyList<Vec3>()
        val landed = ArrayList<Vec3>()
        var aimYRot = Float.NaN

        for (tick in 0 until ASSISTED_MAX_RUN_TICKS) {
            val yRot = if (aimYRot.isNaN()) heading else aimYRot
            val keys = assisted.tick(
                state = state,
                yRot = yRot,
                heading = heading,
                keys = held,
                maxAngle = ASSISTED_MAX_ANGLE,
                jumps = jumps,
                targets = targets,
            ) ?: held
            if (traced.isEmpty() && assisted.target != null) {
                assisted.trace(
                    state = state,
                    yRot = yRot,
                    heading = heading,
                    maxAngle = ASSISTED_MAX_ANGLE,
                    jumps = jumps,
                    targets = targets,
                )
                traced = assisted.arcs.map { it.path.last() }
            }
            val inAir = !state.onGround
            state.tick(yRot, keys.forward, keys.strafe, keys.jump, keys.sprint, keys.shift)
            if (traced.isNotEmpty() && inAir && state.onGround) {
                landed += state.position
            }
            if (traced.isNotEmpty() && landed.size >= traced.size) {
                break
            }
            val turn = assisted.aimYRot(state.position, state.deltaMovement, state.onGround)
            aimYRot = if (assisted.target == null) Float.NaN else turn.ifNaN { aimYRot }
        }
        return traced to landed
    }

    private fun assertLandsAsTraced(traced: List<Vec3>, landed: List<Vec3>) {
        assertEquals(traced.size, landed.size, "landings, traced $traced")
        for ((predicted, actual) in traced.zip(landed)) {
            assertEquals(
                0.0,
                predicted.distanceTo(actual),
                ASSISTED_TRACE_TOLERANCE,
                "traced $predicted, landed $actual",
            )
        }
    }
}
