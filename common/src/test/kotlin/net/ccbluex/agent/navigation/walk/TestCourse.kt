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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.registries.BuiltInRegistries
import java.util.zip.GZIPInputStream

/**
 * A parkour course of a server in a [world], from [start] to the block of [goal].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class TestCourse(val world: TestWorld, val start: Vec3, val goal: BlockPos) {

    companion object {
        /**
         * Reads a course: its start and goal, its block states and rows of equal blocks along x.
         *
         * @agent gemini-4-neon
         * @agent claude-opus-5-6
         */
        fun read(name: String): TestCourse {
            val stream = checkNotNull(TestCourse::class.java.getResourceAsStream("/courses/$name.txt.gz"))
            val lines = GZIPInputStream(stream).bufferedReader().use { it.readLines() }
            val world = TestWorld()
            val states = lines.drop(5).takeWhile { !it.startsWith("RUNS") }
                .map { BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, it, false).blockState.toAgent() }
            for (line in lines.drop(6 + states.size)) {
                val row = line.split(' ').map(String::toInt)
                val (x, y, z, length) = row
                world.fill(x, y, z, x + length - 1, y, z, states[row.last()])
            }
            val goal = generateSequence(BlockPos.containing(position(lines[2])), BlockPos::below)
            return TestCourse(world, position(lines[1]), goal.first(world.terrain()::isStandable))
        }

        private fun position(line: String): Vec3 {
            val (x, y, z) = line.split(' ').drop(1).map(String::toDouble)
            return Vec3(x, y, z)
        }
    }
}
