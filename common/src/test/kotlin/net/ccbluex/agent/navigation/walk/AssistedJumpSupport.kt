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
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.JumpTargets
import net.ccbluex.agent.pathfinder.walk.Jumps
import net.ccbluex.agent.pathfinder.walk.LeapInput
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.EndRodBlock

internal const val ASSISTED_MAX_ANGLE = 35f
internal const val ASSISTED_MAX_JUMP_TICKS = 40
internal const val ASSISTED_LANDING_TOLERANCE = 0.3
internal const val ASSISTED_MAX_RUN_TICKS = 200
internal const val ASSISTED_TRACE_TOLERANCE = 1.0E-3

private const val TICKS_PER_BLOCK = 60

/**
 * Helpers for testing [AssistedJump].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal object AssistedJumpSupport {

    private val QUARTZ = Blocks.QUARTZ_PILLAR.defaultBlockState()

    fun runCourse(
        world: TestWorld,
        start: Vec3,
        course: List<BlockPos>,
        platform: Int = 0,
        end: (PlayerMotion) -> Unit = {},
    ): List<BlockPos> {
        val terrain = world.terrain()
        val abilities = walkAbilities(canParkour = true, riskyJumps = true)
        val jumps = Jumps(terrain, abilities, holdsYRot = true)
        val targets = JumpTargets(terrain)
        val assisted = AssistedJump()
        val state = PlayerMotion(terrain).also { it.reset(start, PlayerMotion.RESTING, onGround = true) }
        val lowest = course.minOf { it.y }
        val stood = ArrayList<BlockPos>()
        var next = 0
        var aimYRot = Float.NaN

        repeat(course.size * TICKS_PER_BLOCK) {
            val on = stoodIndex(state, course, platform)
            if (on >= 0 && stood.lastOrNull() != course[on]) {
                stood += course[on]
                next = on + 1
            }
            if (next >= course.size || state.y < lowest) {
                end(state)
                return stood
            }
            aimYRot = stepAssisted(state, course[next], aimYRot, assisted, jumps, targets)
        }
        end(state)
        return stood
    }

    private fun stoodIndex(state: PlayerMotion, course: List<BlockPos>, platform: Int): Int =
        course.indexOfFirst { block ->
            (-platform..platform).any { dx ->
                (-platform..platform).any { dz -> state.standsOn(block.x + dx, block.y, block.z + dz) }
            }
        }

    private fun stepAssisted(
        state: PlayerMotion,
        target: BlockPos,
        aimYRot: Float,
        assisted: AssistedJump,
        jumps: Jumps,
        targets: JumpTargets,
    ): Float {
        val look = Vec3.atBottomCenterOf(target.above())
        val camera = look.subtract(state.position).yRot
        val yRot = if (aimYRot.isNaN()) camera else aimYRot
        val held = LeapInput(1, 0, jump = state.horizontalCollision, sprint = true)
        val keys = assisted.tick(
            state = state,
            yRot = yRot,
            heading = camera,
            keys = held,
            maxAngle = ASSISTED_MAX_ANGLE,
            jumps = jumps,
            targets = targets,
        ) ?: jumpAtEdge(state, yRot, held)
        state.tick(yRot, keys.forward, keys.strafe, keys.jump, keys.sprint, keys.shift)
        if (assisted.target == null) {
            return Float.NaN
        }
        val turn = assisted.aimYRot(state.position, state.deltaMovement, state.onGround)
        return if (turn.isNaN()) aimYRot else turn
    }

    private fun jumpAtEdge(state: PlayerMotion, yRot: Float, held: LeapInput): LeapInput {
        val probe = state.copy()
        probe.tick(yRot, held.forward, held.strafe, jump = false, sprint = held.sprint)
        val edge = state.onGround && !probe.onGround && state.deltaY <= 0.0
        return LeapInput(held.forward, held.strafe, jump = held.jump || edge, sprint = held.sprint)
    }

    fun course(world: TestWorld, vararg blocks: BlockPos) = blocks.toList().onEach {
        world.set(it.x, it.y, it.z, TestWorld.STONE)
    }

    fun pillar(world: TestWorld, x: Int, top: Int, z: Int): BlockPos {
        world.fill(x, top - 6, z, x, top, z).set(x, top + 1, z, Blocks.CARPET.red().defaultBlockState())
        return BlockPos(x, top + 1, z)
    }

    fun pot(world: TestWorld, x: Int, y: Int, z: Int) {
        world.fill(x, y - 6, z, x, y - 1, z, Blocks.STRIPPED_OAK_LOG.defaultBlockState())
            .set(x, y, z, Blocks.MUD_BRICKS.defaultBlockState())
            .set(x, y + 1, z, Blocks.POTTED_POPPY.defaultBlockState())
    }

    fun quartz(world: TestWorld, x: Int, top: Int, z: Int): BlockPos {
        world.set(x, top, z, QUARTZ).set(x, top - 1, z, rod(Direction.DOWN))
        return BlockPos(x, top, z)
    }

    fun rod(facing: Direction) =
        Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, facing.toMinecraft())

    fun room(x: Int) = TestWorld().fill(x + 1, 18, 1, x + 11, 18, 11)
        .fill(x + 1, 19, 1, x + 11, 23, 1).fill(x + 1, 19, 11, x + 11, 23, 11)
        .fill(x + 1, 19, 1, x + 1, 23, 11).fill(x + 11, 19, 1, x + 11, 23, 11)
}
