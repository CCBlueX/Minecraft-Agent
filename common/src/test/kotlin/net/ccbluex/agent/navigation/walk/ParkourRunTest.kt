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
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.LevelBlocks
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The courses of the parkour game tests, run many times without a client: the looks stray at random, routes and the
 * sprinting the server sends back come late.
 *
 * @agent claude-opus-5-6
 */
internal open class ParkourRunTest {

    /**
     * What the route search reads; not the snapshot itself, which the native search would take.
     */
    protected open fun blocks(world: TestWorld): LevelBlocks = object : LevelBlocks by world.snapshot() {}

    /**
     * Single blocks over the void, [ceiling] over some of them, run in about [ticks] ticks.
     */
    enum class Course(
        val ticks: Int,
        vararg val path: BlockPos,
        val odd: () -> Map<Int, Block> = { emptyMap() },
        val ceiling: List<BlockPos> = emptyList(),
    ) {
        STRAIGHT(50, at(0, 0, 0), at(2, 0, 0), at(5, 0, 0), at(9, 0, 0), at(12, 0, 0)),
        UP(48, at(0, 0, 0), at(2, 1, 0), at(5, 2, 0), at(7, 3, 0), at(10, 4, 0)),
        DOWN(56, at(0, 0, 0), at(4, -1, 0), at(8, -2, 0), at(12, -3, 0), at(14, -4, 0)),
        DIAGONAL(60, at(0, 0, 0), at(2, 0, 1), at(4, 0, 3), at(7, 0, 4), at(9, 0, 6), at(12, 0, 8)),
        TURNS(36, at(0, 0, 0), at(3, 0, 0), at(3, 0, 3), at(0, 0, 4), at(0, 0, 7), at(3, 0, 8)),
        THIN(
            79, at(0, 0, 0), at(3, 0, 0), at(6, 0, 0), at(9, 0, 0), at(12, 0, 0), at(15, 0, 0), at(17, 0, 0),
            odd = { mapOf(1 to Blocks.OAK_FENCE, 3 to Blocks.GLASS_PANE, 5 to Blocks.COBBLESTONE_WALL) },
        ),
        CEILING(32, at(0, 0, 0), at(2, 0, 0), at(4, 0, 0), at(7, 0, 0), ceiling = List(5) { at(it, 3, 0) });

        fun build() = TestWorld().also { world ->
            val odd = odd()
            path.forEachIndexed { index, pos ->
                world.set(pos.x, pos.y, pos.z, (odd[index] ?: Blocks.STONE).defaultBlockState())
            }
            ceiling.forEach { world.set(it.x, it.y, it.z, TestWorld.STONE) }
        }
    }

    @ParameterizedTest
    @EnumSource(Course::class)
    fun `a course is never fallen from`(course: Course) {
        assertTrue(median(course) <= course.ticks)
    }

    @ParameterizedTest
    @EnumSource(Course::class)
    fun `a course is never fallen from with late routes`(course: Course) {
        median(course, lateTicks = LATE_TICKS)
    }

    @ParameterizedTest
    @EnumSource(Course::class, names = ["STRAIGHT", "UP", "DOWN"])
    fun `a course is never fallen from with a speed effect`(course: Course) {
        median(course, speed = FAST)
    }

    /**
     * The median ticks of [RUNS] runs, none of which may fall.
     */
    private fun median(course: Course, lateTicks: Int = 0, speed: Double = WALKING): Int {
        val world = course.build()
        val run = ParkourRun(
            world, blocks(world), onTop(course.path.first()), onTop(course.path.last()), Random(SEED), lateTicks, speed,
        )
        val falls = ArrayList<String>()
        val times = List(RUNS) {
            run.play(course.path.minOf(BlockPos::y).toDouble()).also { took ->
                if (took == null) falls += run.trace.joinToString("\n", "run $it\n", "\n")
            }
        }
        assertEquals(0, falls.size, falls.firstOrNull())
        return times.filterNotNull().sorted()[RUNS / 2]
    }

    private fun onTop(pos: BlockPos) = Vec3(pos.x + 0.5, pos.y + 1.0, pos.z + 0.5)

    private companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        const val RUNS = 50
        const val SEED = 1
        const val LATE_TICKS = 6
        const val WALKING = 0.1
        const val FAST = 0.14
    }
}

private fun at(x: Int, y: Int, z: Int) = BlockPos(x, y, z)
