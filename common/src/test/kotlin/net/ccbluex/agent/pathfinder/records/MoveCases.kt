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

package net.ccbluex.agent.pathfinder.records

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.Columns
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.TestWorld.Companion.STONE
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.pathfinder.WalkJumpTest
import net.ccbluex.agent.pathfinder.WalkStageTest
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LadderBlock

private val jumper = Walker(
    canParkour = true,
    riskyJumps = true,
    opensDoors = false,
    breakTicks = Double.POSITIVE_INFINITY,
)

private val pairs = listOf(
    BlockPos(2, 0, 0), BlockPos(3, 0, 0), BlockPos(4, 0, 0), BlockPos(5, 0, 0), BlockPos(6, 0, 0),
    BlockPos(2, 1, 0), BlockPos(4, 1, 0), BlockPos(5, 1, 0), BlockPos(2, 2, 0), BlockPos(6, -2, 0),
    BlockPos(3, 0, 1), BlockPos(3, 0, 3), BlockPos(1, 1, 1),
)

/**
 * The routes of [WalkJumpTest], and a route for each pair of single blocks it jumps between.
 *
 * @agent claude-opus-5-6
 */
internal fun jumpCases(): List<Case> {
    fun case(name: String, world: TestWorld, goal: BlockPos, walker: Walker = jumper): Case {
        val scene = Scene(world, BlockPos(-2, -2, -2), BlockPos(14, 7, 6))
        return Case(name, scene, Vec3(0.5, 1.0, 0.5), Goal.Blocks(listOf(goal)), walker)
    }

    fun block() = TestWorld().set(0, 0, 0, STONE)
    val jumps = pairs.map { to ->
        case("jump_${to.x}_${to.y}_${to.z}", block().set(to.x, to.y, to.z, STONE), to.above())
    }
    val careful = jumper.copy(riskyJumps = false)
    val three = block().set(3, 0, 0, STONE)
    val dip = TestWorld().fill(-2, -1, -2, 4, -1, 2).fill(-2, 0, 0, 0, 0, 0).fill(2, 0, 0, 2, 1, 0)
    val ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST)
    val shelf = block().fill(4, 1, 0, 4, 6, 0).fill(4, 6, 0, 6, 6, 0).fill(3, 1, 0, 3, 6, 0, ladder)
    val course = listOf(
        BlockPos(2, 0, 0), BlockPos(5, 0, 0), BlockPos(7, 1, 1), BlockPos(9, 1, 4), BlockPos(11, 0, 6),
        BlockPos(14, 0, 6),
    )
    val islands = block().apply { course.forEach { set(it.x, it.y, it.z, STONE) } }
    return jumps + listOf(
        case("jump_careful_over_void", three, BlockPos(3, 1, 0), careful),
        case("jump_careful_over_floor", three.fill(-2, -2, -2, 5, -2, 2), BlockPos(3, 1, 0), careful),
        case("jump_dip", dip, BlockPos(2, 2, 0)),
        case("jump_to_ladder", shelf, BlockPos(5, 7, 0)),
        case("jump_course", islands, course.last().above()),
    )
}

/**
 * The stages of [WalkStageTest].
 *
 * @agent claude-opus-5-6
 */
internal fun stageCases(): List<Case> {
    fun field() = TestWorld().fill(-10, 0, -40, 200, 0, 40)
    fun case(name: String, world: TestWorld, goal: Int, range: Double = 32.0, known: Columns = Columns()): Case {
        val scene = Scene(world, BlockPos(-10, 0, -34), BlockPos(70, 3, 34), known)
        val stage = Goal.Stage(feet(goal, 1, 0), 1.0, range)
        val walker = Walker(opensDoors = false, breakTicks = Double.POSITIVE_INFINITY)
        return Case(name, scene, feet(0, 1, 0), stage, walker)
    }

    val closed = field().fill(-3, 1, -3, 1, 3, 3).fill(-2, 1, -2, 0, 3, 2, AIR)
    val tube = field().fill(-3, 1, -2, 60, 3, 2).fill(-2, 1, -1, 59, 3, 1, AIR)
    return listOf(
        case("stage_far", field(), 150),
        case("stage_past_wall", field().fill(10, 1, -30, 10, 3, 10), 150),
        case("stage_known_end", field(), 25, known = Columns(maxX = 20)),
        case("stage_closed_in", closed, 150),
        case("stage_away", tube, -150),
        case("stage_range_48", field(), 150, range = 48.0),
    )
}
