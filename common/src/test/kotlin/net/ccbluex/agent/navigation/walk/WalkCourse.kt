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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.core.BlockPos as McBlockPos

/**
 * A short way to walk, as the server tests of the Rust core build it: its blocks are the game's commands, from the
 * first block above the floor.
 *
 * @agent claude-opus-5-6
 */
internal data class WalkCourse(
    val name: String,
    val goal: BlockPos,
    val blocks: List<String>,
    val start: BlockPos = BlockPos(0, 0, 0),
    val canPlace: Boolean = false,
    val canBreak: Boolean = false,
    val later: Pair<Int, String>? = null,
) {

    fun world(known: (x: Int, z: Int) -> Boolean = { _, _ -> true }): TestWorld = TestWorld(known).fill(
        -20, GROUND - 4, -12, 20, GROUND - 1, goal.z + 12,
    ).also { world ->
        for (command in blocks) {
            change(command) { pos, state -> world.set(pos.x, pos.y, pos.z, state) }
        }
    }

    fun changeLater(level: TestLevel, tick: Int) {
        if (later?.first == tick) change(later.second, level::change)
    }

    override fun toString(): String = name

    companion object {
        const val GROUND = 20

        private fun change(command: String, set: (McBlockPos, BlockState) -> Unit) {
            val words = command.split(' ')
            val numbers = words.mapNotNull(String::toIntOrNull)
            val state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, words.last(), false).blockState()
            val low = McBlockPos(numbers[0], numbers[1] + GROUND, numbers[2])
            val high = if (words[0] == "fill") McBlockPos(numbers[3], numbers[4] + GROUND, numbers[5]) else low
            for (pos in McBlockPos.betweenClosed(low, high)) set(pos.immutable(), state)
        }

        private val CORRIDOR = listOf(
            "fill -3 0 -2 -3 5 24 stone_bricks",
            "fill 3 0 -2 3 5 24 stone_bricks",
            "fill -3 0 -3 3 5 -3 stone_bricks",
        )
        private val HIGH = listOf("fill -2 11 -3 2 11 2 stone_bricks")

        val ALL = listOf(
            WalkCourse(
                "plain", BlockPos(0, 0, 40), emptyList(),
            ),
            WalkCourse(
                "walls", BlockPos(0, 0, 24), listOf(
                    "fill -9 0 6 4 2 6 stone_bricks",
                    "fill -4 0 12 9 2 12 stone_bricks",
                    "fill -9 0 18 4 2 18 stone_bricks",
                ),
            ),
            WalkCourse(
                "stairs", BlockPos(0, 5, 22), CORRIDOR + listOf(
                    "fill -2 0 4 2 0 4 stone_brick_stairs[facing=south]",
                    "fill -2 0 5 2 0 24 stone_bricks",
                    "fill -2 1 5 2 1 5 stone_brick_stairs[facing=south]",
                    "fill -2 1 6 2 1 24 stone_bricks",
                    "fill -2 2 8 2 2 8 stone_brick_slab",
                    "fill -2 2 9 2 2 24 stone_bricks",
                    "fill -2 3 12 2 3 24 stone_bricks",
                    "fill -2 4 16 2 4 24 stone_bricks",
                ),
            ),
            WalkCourse(
                "doors", BlockPos(0, 0, 20), CORRIDOR + listOf(
                    "fill -2 0 5 2 5 5 stone_bricks",
                    "setblock 0 0 5 oak_door[facing=south,half=lower]",
                    "setblock 0 1 5 oak_door[facing=south,half=upper]",
                    "fill -2 0 11 2 5 11 stone_bricks",
                    "setblock 1 0 11 oak_fence_gate[facing=south]",
                    "fill 1 1 11 1 2 11 air",
                ),
            ),
            WalkCourse(
                "tunnel", BlockPos(0, 0, 18), CORRIDOR + listOf(
                    "fill -2 0 6 2 5 9 dirt",
                ),
                canBreak = true,
            ),
            WalkCourse(
                "bridge", BlockPos(0, 12, 14), HIGH + listOf(
                    "fill -2 11 10 2 11 16 stone_bricks",
                ),
                start = BlockPos(0, 12, 0),
                canPlace = true,
            ),
            WalkCourse(
                "pillar", BlockPos(0, 4, 14), CORRIDOR + listOf(
                    "fill -2 0 6 2 3 24 stone_bricks",
                ),
                canPlace = true,
            ),
            WalkCourse(
                "slow_floor", BlockPos(0, 0, 22), CORRIDOR + listOf(
                    "fill -2 -1 3 2 -1 8 soul_sand",
                    "fill -2 -1 10 2 -1 15 blue_ice",
                    "fill -2 -1 17 2 -1 19 honey_block",
                ),
            ),
            WalkCourse(
                "ladder", BlockPos(0, 5, 12), CORRIDOR + listOf(
                    "fill -2 0 6 2 4 24 stone_bricks",
                    "fill 0 0 5 0 4 5 ladder[facing=north]",
                ),
            ),
            WalkCourse(
                "vines", BlockPos(0, 5, 12), CORRIDOR + listOf(
                    "fill -2 0 6 2 4 24 stone_bricks",
                    "fill 1 0 5 1 4 5 vine[south=true]",
                ),
            ),
            WalkCourse(
                "crouch", BlockPos(0, 0, 16), CORRIDOR + listOf(
                    "fill -2 1 6 2 1 8 stone_brick_slab[type=top]",
                    "fill -2 2 6 2 5 8 stone_bricks",
                ),
            ),
            WalkCourse(
                "flooded", BlockPos(0, 12, 24), HIGH + listOf(
                    "fill -2 7 3 2 11 21 stone_bricks",
                    "fill 0 8 4 0 9 20 water",
                    "fill 0 10 4 0 11 4 water",
                    "fill 0 10 20 0 11 20 water",
                    "fill -2 12 10 2 14 10 stone_bricks",
                    "fill -2 11 22 2 11 26 stone_bricks",
                ),
                start = BlockPos(0, 12, 0),
            ),
            WalkCourse(
                "pool", BlockPos(0, 0, 20), CORRIDOR + listOf(
                    "fill -2 -3 4 2 -1 14 water",
                ),
            ),
            WalkCourse(
                "parkour", BlockPos(0, 3, 24), listOf(
                    "fill -2 1 -3 2 1 2 stone_bricks",
                    "fill 0 1 5 0 1 6 stone_bricks",
                    "fill 1 2 9 1 2 10 stone_bricks",
                    "fill 0 1 13 0 1 14 stone_bricks",
                    "fill 0 1 18 0 1 19 stone_bricks",
                    "fill -2 2 22 2 2 26 stone_bricks",
                ),
                start = BlockPos(0, 2, 0),
            ),
            WalkCourse(
                "narrow", BlockPos(4, 12, 18), HIGH + listOf(
                    "fill 0 11 3 0 11 10 stone_bricks",
                    "fill 0 11 10 4 11 10 stone_bricks",
                    "fill 4 11 10 4 11 20 stone_bricks",
                ),
                start = BlockPos(0, 12, 0),
            ),
            WalkCourse(
                "drops", BlockPos(0, 0, 16), HIGH + listOf(
                    "fill -2 8 3 2 8 6 stone_bricks",
                    "fill -2 5 7 2 5 9 stone_bricks",
                    "fill -2 2 10 2 2 12 stone_bricks",
                ),
                start = BlockPos(0, 12, 0),
            ),
            WalkCourse(
                "lava", BlockPos(0, 0, 20), CORRIDOR + listOf(
                    "fill -2 -1 4 2 -1 16 lava",
                    "fill -2 -1 4 -2 -1 8 stone_bricks",
                    "fill -2 -1 8 2 -1 8 stone_bricks",
                    "fill 2 -1 8 2 -1 16 stone_bricks",
                ),
            ),
            WalkCourse(
                "closing", BlockPos(1, 0, 18), CORRIDOR + listOf(
                    "fill -2 0 9 2 5 9 stone_bricks",
                    "fill 1 0 9 1 1 9 air",
                    "fill -2 0 9 -2 1 9 air",
                ),
                later = 25 to "fill 1 0 9 1 1 9 stone_bricks",
            ),
            WalkCourse(
                "follow", BlockPos(5, 0, 30), emptyList(),
            ),
            WalkCourse(
                "far", BlockPos(0, 0, 220), emptyList(),
            ),
        )
    }
}
