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

package net.ccbluex.agent.pathfinder.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.TestWorld.Companion.STONE
import net.ccbluex.agent.pathfinder.walkAbilities
import net.minecraft.world.level.block.Blocks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [Course], [Moves], and [isStraightWalkable] edge cases.
 *
 * @agent gemini-4-neon
 */
class WalkCourseAndMovesTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `course catchesFall returns false over lava and unknown void`() {
        val abilities = walkAbilities(canParkour = true, safeFall = 3)

        val lavaWorld = TestWorld()
            .fill(0, 0, 0, 0, 0, 0)
            .set(1, 0, 0, Blocks.LAVA.defaultBlockState())
            .fill(2, 0, 0, 2, 0, 0)
        val lavaCourse = Course(lavaWorld.terrain(), abilities)
        lavaCourse.set(0.5, 1.0, 0.5, BlockPos(2, 1, 0), 1.0)
        assertFalse(lavaCourse.isSafe())

        val unknownWorld = TestWorld { x, _ -> x != 1 }.fill(0, 0, 0, 0, 0, 0).fill(2, 0, 0, 2, 0, 0)
        val unknownCourse = Course(unknownWorld.terrain(), abilities)
        unknownCourse.set(0.5, 1.0, 0.5, BlockPos(2, 1, 0), 1.0)
        assertFalse(unknownCourse.isSafe())

        val solidWorld = TestWorld().fill(0, 0, 0, 2, 0, 0)
        val solidCourse = Course(solidWorld.terrain(), abilities)
        solidCourse.set(0.5, 1.0, 0.5, BlockPos(2, 1, 0), 1.0)
        assertTrue(solidCourse.isSafe())
    }

    @Test
    fun `moves safeBridges leaves changes places empty when bridge over drop is rejected`() {
        val world = TestWorld.flat().fill(1, -20, -2, 1, 0, 2, AIR)
        val abilities = walkAbilities(canPlace = true, safeFall = 3).apply { safeBridges = true }
        val moves = Moves(world.terrain(), abilities)

        assertNull(moves.step(BlockPos(0, 1, 0), BlockPos(1, 2, 0)))
        assertTrue(moves.changes.places.isEmpty())

        val ditch = TestWorld.flat().set(1, -1, 0, STONE).set(1, 0, 0, AIR).set(1, 1, 0, STONE)
        val digMoves = Moves(ditch.terrain(), walkAbilities(canBreak = true, breakTicks = 20.0))
        val fall = assertNotNull(digMoves.step(BlockPos(0, 1, 0), BlockPos(1, 0, 0)))
        assertEquals(Move.FALL, fall.move)
        assertTrue(BlockPos(1, 1, 0) in fall.breaks)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a block is left diagonally past open corners without a hazard only`() {
        fun move(world: TestWorld) =
            Moves(world.set(1, 1, 1, STONE).terrain(), walkAbilities()).step(BlockPos(1, 2, 1), BlockPos(0, 1, 0))?.move

        assertEquals(Move.FALL, move(TestWorld.flat()))
        assertNull(move(TestWorld.flat().set(1, 1, 0, Blocks.LAVA.defaultBlockState())))
        assertNull(move(TestWorld.flat().set(1, 2, 0, STONE)))
    }

    @Test
    fun `isStraightWalkable handles zero horizontal distance and minY floor`() {
        val flat = TestWorld.flat().terrain()
        assertTrue(isStraightWalkable(flat, Vec3(0.5, 1.0, 0.5), Vec3(0.5, 1.0, 0.5), 0.0, 3))
        assertFalse(isStraightWalkable(flat, Vec3(0.5, 2.0, 0.5), Vec3(0.5, 1.0, 0.5), 0.0, 3))
        assertTrue(isStraightWalkable(flat, Vec3(0.5, 2.0, 0.5), Vec3(0.5, 1.0, 0.5), 1.0, 3))

        val bottomFloor = TestWorld().fill(-1, -64, -1, 1, -64, 1).terrain()
        assertTrue(isStraightWalkable(bottomFloor, Vec3(0.5, -63.0, 0.5), Vec3(0.5, -63.0, 0.5), 0.0, 3))
    }
}
