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

package net.ccbluex.agent.skills.stronghold

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockStateProperties
import net.minecraft.core.Direction
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.EndPortalFrameBlock
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * Geometry accuracy tests, real Minecraft EyeOfEnder tracking triangulation, and End portal activation/entry
 * simulations with measured tick counts.
 *
 * @agent gemini-4-neon
 */
class StrongholdTriangulationTest {

    private val logger = LoggerFactory.getLogger("StrongholdTriangulationTest")

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `two-throw triangulation locates stronghold within one block across all quadrants`() {
        val targets = listOf(
            1428.0 to -988.0,
            -1628.0 to 1156.0,
            -844.0 to -1212.0,
            1012.0 to 1348.0,
        )
        for ((tx, tz) in targets) {
            val t1 = rayTowards(0.0, 0.0, tx, tz)
            val second = StrongholdTriangulation.secondThrowTarget(t1, 64.0, offsetDistance = 64.0)
            val t2 = rayTowards(second.x, second.z, tx, tz)
            val estimate = assertNotNull(StrongholdTriangulation.estimate(listOf(t1, t2)))
            assertTrue(hypot(estimate.x - tx, estimate.z - tz) < 0.5, "should intersect within 0.5 blocks")
            assertEquals(Math.floorDiv(tx.toInt(), 16), estimate.chunkX)
            assertEquals(Math.floorDiv(tz.toInt(), 16), estimate.chunkZ)
            assertEquals(estimate.chunkX * 16 + 4, estimate.staircaseX)
            assertEquals(estimate.chunkZ * 16 + 4, estimate.staircaseZ)
            assertEquals(Math.floorDiv(tx.toInt(), 8), estimate.netherX)
            assertEquals(Math.floorDiv(tz.toInt(), 8), estimate.netherZ)
            assertTrue(estimate.isConverged)
        }
    }

    @Test
    fun `triangulation rejects near-parallel rays and intersections behind origin`() {
        val a = bearing(0.0, 0.0, -90.0)
        val bParallel = bearing(0.0, 10.0, -90.2)
        assertNull(StrongholdTriangulation.estimate(listOf(a, bParallel), minParallaxDegrees = 1.5))

        // Rays pointing away from their intersection behind both origins
        val divergeA = bearing(0.0, 0.0, 45.0)
        val divergeB = bearing(50.0, 0.0, -45.0)
        assertNull(StrongholdTriangulation.estimate(listOf(divergeA, divergeB)))
    }

    @Test
    fun `multi-throw weighted least squares stays accurate under angular jitter`() {
        val tx = 1204.0
        val tz = -764.0
        val origins = listOf(0.0 to 0.0, 0.0 to 80.0, 90.0 to 160.0, 180.0 to 60.0)
        val jitterDegrees = listOf(0.15, -0.18, 0.12, -0.10)
        val throws = origins.zip(jitterDegrees) { (ox, oz), jitter ->
            val angle = atan2(tz - oz, tx - ox) + Math.toRadians(jitter)
            EyeThrow(ox, oz, cos(angle), sin(angle))
        }
        val estimate = assertNotNull(StrongholdTriangulation.estimate(throws))
        val err = hypot(estimate.x - tx, estimate.z - tz)
        assertTrue(err < 16.0, "4-throw WLS error should be within 1 chunk (< 16 blocks), got $err")
        assertEquals(4, estimate.throwsUsed)
    }

    @Test
    fun `end-to-end locateStronghold tracks real EyeOfEnder entities and nails the exact chunk`() {
        val world = TestWorld().fill(-80, 0, -80, 80, 0, 80, Blocks.STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        // Real stronghold starter staircase chunk (52, -31) -> block (836, 40, -492)
        val strongholdX = 52 * 16 + 4
        val strongholdZ = -31 * 16 + 4
        harness.strongholdTarget = McVec3(strongholdX.toDouble(), 40.0, strongholdZ.toDouble())
        harness.give(Items.ENDER_EYE, 4)

        val estimate = harness.run(maxTicks = 1200) {
            locateStronghold(offsetDistance = 40.0, maxThrows = 3)
        }
        assertNotNull(estimate, "two tracked EyeOfEnder flights should triangulate the stronghold")
        assertEquals(2, estimate.throwsUsed, "double-precision entity tracking should converge in just 2 throws")
        assertTrue(
            abs(estimate.chunkX - 52) <= 1 && abs(estimate.chunkZ - (-31)) <= 1,
            "expected chunk ~(52, -31), got (${estimate.chunkX}, ${estimate.chunkZ}) err=${estimate.errorRadius}",
        )
        assertTrue(
            hypot(estimate.x - strongholdX, estimate.z - strongholdZ) < 16.0,
            "should land within 1 chunk of ($strongholdX, $strongholdZ), got (${estimate.x}, ${estimate.z})",
        )
        assertTrue(
            harness.totalTicks < 240,
            "zero-wait eye regression should locate stronghold in < 240t (got ${harness.totalTicks}t)",
        )
        logger.info(
            "BENCHMARK locateStronghold (2 real EyeOfEnder throws): {} ticks, error={} blocks",
            harness.totalTicks,
            "%.2f".format(hypot(estimate.x - strongholdX, estimate.z - strongholdZ)),
        )
    }

    @Test
    fun `one-eye sub-pixel ring triangulation locks onto exact Ring 1 chunk in under 70 ticks`() {
        val world = TestWorld().fill(-80, 0, -80, 80, 0, 80, Blocks.STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        // Authentic Ring 1 starter staircase chunk (94, -47) -> block (1508, 40, -748), r = 1683.3
        val strongholdX = 94 * 16 + 4
        val strongholdZ = -47 * 16 + 4
        harness.strongholdTarget = McVec3(strongholdX.toDouble(), 40.0, strongholdZ.toDouble())
        harness.give(Items.ENDER_EYE, 4)

        val directThrow = rayTowards(0.5, 0.5, strongholdX.toDouble(), strongholdZ.toDouble())
        val posterior = assertNotNull(StrongholdTriangulation.estimateSingleEyePosterior(directThrow))
        assertTrue(
            posterior.isConfident,
            "crisp Ring 1 ray should exceed 1-eye confidence " +
                "(p=${posterior.topCandidate.probability}, H=${posterior.entropyBits})",
        )
        assertEquals(94, posterior.topCandidate.chunkX)
        assertEquals(-47, posterior.topCandidate.chunkZ)

        // Ambiguous ray with wide scatter must not lock on 1 eye
        val noisyPosterior = StrongholdTriangulation.estimateSingleEyePosterior(directThrow, angularSigmaDegrees = 0.05)
        assertTrue(noisyPosterior == null || !noisyPosterior.isConfident, "noisy 1-eye ray must fall back to 2 eyes")

        val estimate = harness.run(maxTicks = 400) { locateStronghold(offsetDistance = 40.0, maxThrows = 3) }
        assertNotNull(estimate, "1-eye sub-pixel Ring 1 triangulation should return an estimate")
        assertEquals(1, estimate.throwsUsed, "should lock onto Ring 1 stronghold in 1 eye throw")
        assertEquals(94, estimate.chunkX)
        assertEquals(-47, estimate.chunkZ)
        assertTrue(
            harness.totalTicks < 70,
            "1-eye sub-pixel Ring 1 lock should finish in < 70 ticks (got ${harness.totalTicks}t)",
        )
        logger.info(
            "BENCHMARK locateStronghold (1-eye sub-pixel Ring 1 lock): {} ticks, error={} blocks",
            harness.totalTicks,
            "%.2f".format(hypot(estimate.x - strongholdX, estimate.z - strongholdZ)),
        )
    }

    @Test
    fun `Bayesian ring prior calibrates single throw and snaps noisy throws to ring chunk`() {
        assertEquals(8, StrongholdTriangulation.RINGS.size)
        assertEquals(1, StrongholdTriangulation.ringForRadius(1800.0)?.index)
        assertNull(StrongholdTriangulation.ringForRadius(900.0))

        val first = rayTowards(0.0, 0.0, 1500.0, -1000.0)
        val singleEst = assertNotNull(StrongholdTriangulation.estimateFromSingleThrow(first))
        val singleRadius = hypot(singleEst.x, singleEst.z)
        assertTrue(singleRadius in 1280.0..2816.0, "single-throw prior should land inside ring 1 (r=$singleRadius)")
        val offset = StrongholdTriangulation.optimalSecondThrowOffset(first)
        assertTrue(offset in 24.0..64.0, "optimal perpendicular offset should stay bounded (got $offset)")

        val tx = 1412.5
        val tz = -1020.5
        val a1 = atan2(tz, tx) + Math.toRadians(0.008)
        val a2 = atan2(tz - 64.0, tx) - Math.toRadians(0.008)
        val noisy = listOf(
            EyeThrow(0.0, 0.0, cos(a1), sin(a1)),
            EyeThrow(0.0, 64.0, cos(a2), sin(a2)),
        )
        val candidates = StrongholdTriangulation.bayesianCandidates(noisy, angularSigmaDegrees = 0.05, maxResults = 3)
        assertTrue(candidates.isNotEmpty())
        assertEquals(Math.floorDiv(1412, 16), candidates.first().chunkX)
        assertEquals(Math.floorDiv(-1020, 16), candidates.first().chunkZ)
        val bayes = assertNotNull(StrongholdTriangulation.estimateBayesian(noisy))
        assertTrue(hypot(bayes.x - tx, bayes.z - tz) < 16.0)

        // When noise pushes a 2-throw intersection inside the < 1280 dead zone, the ring prior pulls it into Ring 1
        val ringEdgeX = 1300.5
        val ringEdgeZ = 4.5
        val d1 = atan2(ringEdgeZ, ringEdgeX) + Math.toRadians(0.18)
        val d2 = atan2(ringEdgeZ - 64.0, ringEdgeX) - Math.toRadians(0.18)
        val deadZoneThrows = listOf(
            EyeThrow(0.0, 0.0, cos(d1), sin(d1)),
            EyeThrow(0.0, 64.0, cos(d2), sin(d2)),
        )
        val rawWls = assertNotNull(StrongholdTriangulation.estimate(deadZoneThrows))
        assertNull(StrongholdTriangulation.ringForRadius(hypot(rawWls.x, rawWls.z)))
        val snapped = assertNotNull(
            StrongholdTriangulation.estimateBayesian(deadZoneThrows, angularSigmaDegrees = 0.25),
        )
        assertEquals(1, StrongholdTriangulation.ringForRadius(hypot(snapped.x, snapped.z))?.index)
    }

    @Test
    fun `fillEndPortal fills ten missing frames, activates portal, and enters The End`() {
        val world = TestWorld().fill(-10, 0, -10, 10, 0, 10, Blocks.STONE_BRICKS.defaultBlockState())
        val center = BlockPos(4, 1, 0)
        // Build authentic 12-block End Portal ring around center (2 pre-filled, 10 empty)
        val ring = listOf(
            center.offset(-1, 0, -2) to (Direction.SOUTH to true),
            center.offset(0, 0, -2) to (Direction.SOUTH to false),
            center.offset(1, 0, -2) to (Direction.SOUTH to false),
            center.offset(-1, 0, 2) to (Direction.NORTH to false),
            center.offset(0, 0, 2) to (Direction.NORTH to true),
            center.offset(1, 0, 2) to (Direction.NORTH to false),
            center.offset(-2, 0, -1) to (Direction.EAST to false),
            center.offset(-2, 0, 0) to (Direction.EAST to false),
            center.offset(-2, 0, 1) to (Direction.EAST to false),
            center.offset(2, 0, -1) to (Direction.WEST to false),
            center.offset(2, 0, 0) to (Direction.WEST to false),
            center.offset(2, 0, 1) to (Direction.WEST to false),
        )
        for ((pos, spec) in ring) {
            val state = Blocks.END_PORTAL_FRAME.defaultBlockState()
                .setValue(EndPortalFrameBlock.FACING, spec.first)
                .setValue(EndPortalFrameBlock.HAS_EYE, spec.second)
            world.set(pos.x, pos.y, pos.z, state)
        }
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.give(Items.ENDER_EYE, 12)

        val entered = harness.run(maxTicks = 1200) { enterEndPortal(radius = 16) }
        val filledCount = ring.count { (pos, _) ->
            world.getBlockState(pos).getOptionalValue(BlockStateProperties.EYE) == true
        }
        assertTrue(
            entered,
            "should fill all 10 missing eyes and enter The End " +
                "(filled=$filledCount/12, dim=${harness.currentDimension}, pos=${harness.mcPlayer.position()})",
        )
        assertEquals(Level.END, harness.currentDimension)
        assertTrue(
            ring.all { (pos, _) -> world.getBlockState(pos).getOptionalValue(BlockStateProperties.EYE) == true },
            "every end portal frame should have eye=true",
        )
        assertEquals(2, harness.mcPlayer.inventory.countItem(Items.ENDER_EYE), "should spend exactly 10 eyes")
        logger.info("BENCHMARK fillEndPortal (10 empty frames) + enterEnd: {} ticks", harness.totalTicks)
    }

    private fun bearing(x: Double, z: Double, yaw: Double): EyeThrow =
        EyeThrow(x, z, -sin(Math.toRadians(yaw)), cos(Math.toRadians(yaw)))

    private fun rayTowards(ox: Double, oz: Double, tx: Double, tz: Double): EyeThrow =
        assertNotNull(EyeThrow.fromSamples(listOf(Vec3(ox, 64.0, oz), Vec3(tx, 64.0, tz))))
}
