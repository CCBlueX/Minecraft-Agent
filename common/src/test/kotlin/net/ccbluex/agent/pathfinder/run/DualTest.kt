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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.found
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.simulation.BlockColliders
import net.ccbluex.agent.simulation.BlockGrid
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Shapes.EPSILON
import net.ccbluex.agent.world.block.VoxelShape
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [Dual] interior-point solver, [BoxDestination], overhang edge-ledge [Spots], dry-only field fallback, and
 * full-cube bitmask collision parity.
 *
 * @agent gemini-4-neon
 */
internal class DualTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private fun vanillaGrid(world: TestWorld): BlockGrid = object : BlockGrid {
        override fun state(x: Int, y: Int, z: Int): BlockState = world.getBlockState(BlockPos(x, y, z))
        override fun shape(x: Int, y: Int, z: Int): VoxelShape =
            state(x, y, z).getCollisionShape(world, BlockPos(x, y, z))
    }

    @Test
    fun `choleskySolve solves symmetric positive definite systems accurately`() {
        val matrix = doubleArrayOf(
            4.0, 0.0, 0.0,
            2.0, 5.0, 0.0,
            1.0, 3.0, 6.0,
        )
        val right = doubleArrayOf(11.0, 21.0, 25.0)
        Schur.choleskySolve(matrix, right, 3)
        assertEquals(1.0, right[0], 1.0E-9)
        assertEquals(2.0, right[1], 1.0E-9)
        assertEquals(3.0, right[2], 1.0E-9)
    }

    @Test
    fun `dual solver satisfies half-space detour and proves infeasible goals`() {
        val steps = Array(20) { Dual.MotionStep(push = 0.13, kept = 0.546) }
        val goal = Dual.Objective(at = 20, posX = 1.0, posZ = 0.0, bound = 4.0)
        val dual = Dual(steps = steps, startX = 0.0, startZ = 0.0, goal = goal)
        val halves = listOf(Dual.Half(at = 10, axis = 1, sign = -1.0, bound = -1.0))
        val forces = listOf(Dual.Force(0.1))
        val solved = dual.solve(halves = halves, forces = forces, firstBlur = 0.1, lastBlur = 1.0E-5, least = 0.0)
        assertEquals(true, solved)
        val curve = dual.curve()
        assertTrue(curve.pz[10] >= 0.99, "Expected detour z >= 1.0, got ${curve.pz[10]}")
        assertTrue(curve.px[20] > 4.0, "Expected forward progress past x=4.0, got ${curve.px[20]}")

        val impossible = Dual.Objective(at = 20, posX = 1.0, posZ = 0.0, bound = 20.0)
        val infDual = Dual(steps = steps, startX = 0.0, startZ = 0.0, goal = impossible)
        assertNull(infDual.solve(halves = emptyList(), forces = emptyList(), least = 0.0))
    }

    @Test
    fun `box destination guides a run into a 3D finish volume with zero drift`() {
        val world = TestWorld()
            .fill(0, 0, -1, 12, 0, 1)
            .fill(4, 1, 0, 5, 2, 0)
        val start = TestWorld.feet(0, 1, 0)
        val finishBox = AABB(9.25, 1.3, -1.25, 12.75, 4.8, 2.25)
        val dest = BoxDestination(finishBox)
        assertTrue(dest.isGoal(10, 1, 0))
        assertTrue(dest.isGoal(10, 0, 0), "Head height 1.8 reaches into floating minY=1.3")
        assertFalse(dest.isGoal(2, 1, 0))
        assertTrue(dest.distance(2, 1, 0) > 6.0)

        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = dest,
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = 90f,
        )
        val run = found(RouteSearch(course, seed = 0, deadline = Long.MAX_VALUE).advanceToEnd())
        val motion = PlayerMotion(vanillaGrid(world))
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        var touched = false
        for (tick in run.ticks) {
            motion.tick(
                yRot = tick.yRot,
                forward = tick.forward,
                strafe = tick.strafe,
                jump = tick.isJumping,
                sprint = tick.isForward,
                sneak = tick.isSneaking,
            )
            assertTrue(motion.position.closerThan(tick.position, 1.0E-5))
            if (course.isInOuterGoal(motion)) touched = true
        }
        assertTrue(touched, "Expected run to touch finish box")
        assertTrue(course.isAtGoal(motion))
    }

    @Test
    fun `overhang edge ledge creates off-center spot when adjacent column is blocked by a wall`() {
        val world = TestWorld()
            .fill(0, 0, 0, 0, 0, 5)
            .fill(0, 1, 0, 0, 2, 5, Blocks.COBBLESTONE_WALL.defaultBlockState())
        val terrain = world.terrain()
        val clearance = Clearance(terrain, MotionTraits.DEFAULT.jumpHeight, canClimb = true, canSwim = true)
        val spots = Spots(terrain, clearance, canClimb = true, canSwim = true)
        assertNull(spots.at(0, 1, 2), "Wall column itself should not be standable")
        val ledge = assertNotNull(spots.at(1, 1, 2), "Adjacent air column should have overhang ledge spot")
        assertEquals(1.0, ledge.top, 1.0E-6)
        assertTrue(ledge.centerX < 1.4, "Expected centerX shifted toward neighbor ledge, got ${ledge.centerX}")
    }

    @Test
    fun `dry-only field excludes water and rebuildField restores water routing`() {
        val world = TestWorld()
            .fill(0, 0, 0, 2, 0, 0)
            .fill(3, -1, 0, 11, -1, 0)
            .fill(3, 0, 0, 11, 0, 0, Blocks.WATER.defaultBlockState())
            .fill(12, 0, 0, 14, 0, 0)
        val start = TestWorld.feet(0, 1, 0)
        val goal = NearDestination(TestWorld.feet(13, 1, 0), 0.7)
        val course = Course(
            terrain = world.terrain(),
            position = start,
            yRot = -90f,
            goal = goal,
            traits = MotionTraits.DEFAULT,
            maxFall = 3,
            viewStep = 0.15f,
            maxTurn = 90f,
        )
        val dry = course.fieldWith(Field.PACE, waterScale = 1.0, allowWater = false)
        while (!dry.isDone) dry.advance()
        assertEquals(Float.MAX_VALUE, dry.ticks, "Dry-only field must reject water-only route")
        val wet = course.rebuildField(Field.PACE, waterScale = 8.0, allowWater = true)
        while (!wet.isDone) wet.advance()
        assertTrue(wet.ticks < Float.MAX_VALUE, "Rebuilt wet field should reach water-only goal")
    }

    @Test
    fun `full-cube bitmask collision matches box collider bit-for-bit`() {
        val world = TestWorld()
            .fill(0, 0, -2, 8, 0, 2)
            .fill(3, 1, 0, 3, 2, 0)
            .fill(5, 1, -1, 5, 2, 1)
            .fill(2, 3, -1, 6, 3, 1)
        val fast = BlockColliders(vanillaGrid(world))
        val ref = BlockColliders(vanillaGrid(world))
        val boxes = listOf(
            AABB(minX = 2.2, minY = 1.0, minZ = -0.3, maxX = 2.8, maxY = 2.8, maxZ = 0.3),
            AABB(minX = 4.2, minY = 1.1, minZ = -0.2, maxX = 4.8, maxY = 2.9, maxZ = 0.4),
            AABB(minX = 1.4, minY = 1.0, minZ = 0.4, maxX = 2.0, maxY = 2.8, maxZ = 1.0),
        )
        val moves = listOf(
            Vec3(0.45, -0.18, 0.25),
            Vec3(-0.35, 0.32, -0.40),
            Vec3(0.60, 0.0, -0.15),
            Vec3(-0.20, -0.55, 0.50),
        )
        for (b in boxes) {
            for (v in moves) {
                val cMinX = minOf(b.minX, b.minX + v.x)
                val cMinY = minOf(b.minY, b.minY + v.y)
                val cMinZ = minOf(b.minZ, b.minZ + v.z)
                val cMaxX = maxOf(b.maxX, b.maxX + v.x)
                val cMaxY = maxOf(b.maxY, b.maxY + v.y)
                val cMaxZ = maxOf(b.maxZ, b.maxZ + v.z)
                val fx = Mth.floor(cMinX - EPSILON)
                val fy = Mth.floor(cMinY - EPSILON)
                val fz = Mth.floor(cMinZ - EPSILON)
                val ax = Mth.floor(cMaxX + EPSILON) - fx
                val ay = Mth.floor(cMaxY + EPSILON) - fy
                val az = Mth.floor(cMaxZ + EPSILON) - fz
                val around = fast.around(fx, fy, fz)
                val mask = around.subMask(ax, ay, az)
                assertEquals(0L, around.nonCube and mask)
                fast.setProbe(minX = b.minX, minY = b.minY, minZ = b.minZ, maxX = b.maxX, maxY = b.maxY, maxZ = b.maxZ)
                fast.movedX = v.x
                fast.movedY = v.y
                fast.movedZ = v.z
                around.collideCubes(
                    out = fast, active = around.solid and mask,
                    firstX = fx, firstY = fy, firstZ = fz, alongPack = ax or (ay shl 4) or (az shl 8),
                )
                ref.collect(minX = cMinX, minY = cMinY, minZ = cMinZ, maxX = cMaxX, maxY = cMaxY, maxZ = cMaxZ)
                ref.collide(
                    dx = v.x, dy = v.y, dz = v.z,
                    minX = b.minX, minY = b.minY, minZ = b.minZ, maxX = b.maxX, maxY = b.maxY, maxZ = b.maxZ,
                )
                assertEquals(ref.movedX, fast.movedX)
                assertEquals(ref.movedY, fast.movedY)
                assertEquals(ref.movedZ, fast.movedZ)
            }
        }
    }
}
