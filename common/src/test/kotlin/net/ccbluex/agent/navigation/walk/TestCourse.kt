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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.registries.BuiltInRegistries
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

/**
 * A parkour course of a server in a [world], from [start] to where the player touches [finish], which took the
 * quickest human [record] ticks.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class TestCourse(val world: TestWorld, val start: Vec3, val finish: AABB, val record: Int) {

    /**
     * The block to stand on below the middle of the [finish].
     */
    val goal: BlockPos = generateSequence(BlockPos.containing(finish.center), BlockPos::below)
        .takeWhile { it.y > world.minY }.firstOrNull(world.terrain()::isStandable)
        ?: BlockPos.containing(finish.center)

    companion object {
        private const val TICKS_PER_SECOND = 20

        /**
         * Half the side of the finish of a course that only tells its middle.
         */
        private const val FINISH = 1.75

        fun read(name: String): TestCourse =
            read(checkNotNull(TestCourse::class.java.getResourceAsStream("/courses/$name.txt.gz")))

        /**
         * Reads a course: its start and finish, its block states and rows of equal blocks along x. Of an `unknown`
         * one nothing is known.
         *
         * @agent gemini-4-neon
         * @agent claude-opus-5-6
         */
        fun read(stream: InputStream): TestCourse {
            val lines = GZIPInputStream(stream).bufferedReader().use { it.readLines() }
            val world = TestWorld()
            val states = lines.drop(5).takeWhile { !it.startsWith("RUNS") }.map { state ->
                state.takeIf { it != "unknown" }
                    ?.let { BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, it, false).blockState.toAgent() }
            }
            for (line in lines.drop(6 + states.size)) {
                val row = line.split(' ').map(String::toInt)
                val (x, y, z, length) = row
                val state = states[row.last()]
                if (state == null) world.forget(x, y, z, length) else world.fill(x, y, z, x + length - 1, y, z, state)
            }
            val (x, y, z) = numbers(lines[1])
            val finish = numbers(lines[2])
            val (minX, minY, minZ) = if (finish.size == 6) finish else finish.map { it - FINISH }
            val (maxX, maxY, maxZ) = if (finish.size == 6) finish.drop(3) else finish.map { it + FINISH }
            val record = (numbers(lines[3]).first() * TICKS_PER_SECOND).roundToInt()
            return TestCourse(world, Vec3(x, y, z), AABB(minX, minY, minZ, maxX, maxY, maxZ), record)
        }

        private fun numbers(line: String): List<Double> = line.split(' ').mapNotNull(String::toDoubleOrNull)
    }
}
