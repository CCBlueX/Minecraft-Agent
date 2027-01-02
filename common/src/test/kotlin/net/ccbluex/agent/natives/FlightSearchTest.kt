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

package net.ccbluex.agent.natives

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.Flyer
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.flight.FlyAbilities
import net.ccbluex.agent.pathfinder.flight.Route
import net.ccbluex.agent.pathfinder.flight.isClearLine
import net.ccbluex.agent.pathfinder.glide.Passage
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.route.StageDestination
import net.ccbluex.agent.simulation.MotionTraits
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.io.path.Path
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.measureTimedValue

/**
 * @agent claude-opus-5-6
 */
class FlightSearchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val WORLDS = 3
        private const val ROUTES = 8
        private val CREATIVE = FlyAbilities.creative(0.05f, isFlying = true)
        private val LIMITS = Limits(
            256.0, maxVisitedNodes = 120_000, visitedNodesPerSlice = 8_000, maxComputeNanos = Long.MAX_VALUE,
        )
    }

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    /**
     * Buildings with streets between them, or rock with caves and tunnels.
     */
    private fun world(random: Random, isCave: Boolean): TestWorld {
        val world = TestWorld().fill(0, 0, 0, 79, if (isCave) 47 else 0, 79)
        repeat(if (isCave) 90 else 60) {
            val (x, z) = random.nextInt(4, 66) to random.nextInt(4, 66)
            val y = if (isCave) random.nextInt(3, 36) else 1
            val size = Triple(random.nextInt(4, 14), random.nextInt(4, if (isCave) 9 else 36), random.nextInt(4, 14))
            val state = if (isCave) AIR else TestWorld.STONE
            world.fill(x, y, z, minOf(x + size.first, 75), minOf(y + size.second, 44), minOf(z + size.third, 75), state)
        }
        return world
    }

    private class Totals(var kotlin: Double = 0.0, var native: Double = 0.0, var worst: Double = 0.0) {
        var kotlinTime: Duration = Duration.ZERO
        var nativeTime: Duration = Duration.ZERO
        var count: Int = 0
        var dearer: Int = 0
    }

    private fun Totals.add(name: String, search: (Flyer) -> Search<Route>, cost: (Route) -> Double): Route? {
        val (expected, expectedTime) = measureTimedValue { search(Flyer.KOTLIN).advanceToEnd() }
        val (actual, actualTime) = measureTimedValue { search(Flyer.NATIVE).advanceToEnd() }
        val old = (expected as? Outcome.Found)?.value?.takeIf { it.canReach } ?: return null
        val new = assertIs<Outcome.Found<Route>>(actual, name).value
        assertTrue(new.canReach, "$name ends at ${new.end}")
        kotlinTime += expectedTime
        nativeTime += actualTime
        kotlin += cost(old)
        native += cost(new)
        val times = cost(new) / cost(old)
        if (times > 1.001) dearer++
        worst = max(worst, times)
        count++
        return new
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `flies where Kotlin does and no longer`(isCave: Boolean) {
        val (flights, airways) = Totals() to Totals()
        for (seed in 0 until WORLDS) {
            val random = Random(seed)
            val world = world(random, isCave)
            val terrain = world.terrain()
            val terrains = Flyer.entries.associateWith { it.terrain(world) }
            val spots = generateSequence {
                BlockPos(random.nextInt(5, 75), random.nextInt(2, 44), random.nextInt(5, 75))
            }
            val open = spots
                .filter { terrain.isClear(Passage.box(Vec3.atBottomCenterOf(it), 1.1)) }
            for ((from, to) in open.chunked(2).take(ROUTES)) {
                val (start, end) = Vec3.atBottomCenterOf(from) to Vec3.atBottomCenterOf(to)
                val goal = NearDestination(end, 1.0)
                val name = "$seed: $start to $end"
                val route = flights.add(
                    name,
                    { it.flight(terrains.getValue(it), start, goal, CREATIVE, LIMITS) },
                    { route ->
                        route.cost { ticks(it) } + route.length { terrain.isStandable(it) }
                    },
                )
                route?.points?.zipWithNext()?.forEach { (a, b) ->
                    assertTrue(isClearLine(terrain, a, b) || a.distanceTo(b) < 2.0, "$name: $a to $b")
                }
                airways.add(
                    name,
                    { it.airway(terrains.getValue(it), start, goal, 1.0, LIMITS) },
                    { way ->
                        way.cost { it.length() + 3 * max(0.0, it.y) } + way.length {
                            !terrain.isClear(Passage.box(Vec3.atBottomCenterOf(it), 2.5))
                        }
                    },
                )
            }
        }
        for ((name, totals) in listOf("flight" to flights, "airway" to airways)) {
            println(
                "$name, caves $isCave: ${totals.count} routes, ${totals.dearer} dearer, worst ${totals.worst}, " +
                    "${totals.native} of ${totals.kotlin}, ${totals.nativeTime} instead of ${totals.kotlinTime}",
            )
            assertTrue(totals.native <= totals.kotlin * 1.001, "$name: ${totals.native} instead of ${totals.kotlin}")
        }
    }

    private fun Route.cost(cost: (Vec3) -> Double): Double =
        points.zipWithNext().sumOf { (from, to) -> cost(to.subtract(from)) }

    /**
     * Blocks of this route in cells that are [inside].
     */
    private fun Route.length(inside: (BlockPos) -> Boolean): Double = points.zipWithNext().sumOf { (from, to) ->
        val length = from.distanceTo(to)
        val samples = max(1, (length * 4).toInt())
        val met = (1..samples).count { inside(BlockPos.containing(from.lerp(to, it.toDouble() / samples))) }
        length * met / samples
    }

    private fun ticks(delta: Vec3): Double =
        max(hypot(delta.x, delta.z) * CREATIVE.horizontalCost, abs(delta.y) * CREATIVE.verticalCost)

    @Test
    fun `flies in stages towards what is out of sight`() {
        val terrain = Flyer.NATIVE.terrain(TestWorld.flat().fill(20, 1, -40, 20, 20, 20))
        val start = feet(0, 5, 0)
        val goal = StageDestination(NearDestination(feet(300, 5, 0), 1.0), start, 30.0, terrain)
        for (search in listOf(
            Flyer.NATIVE.flight(terrain, start, goal, CREATIVE, LIMITS),
            Flyer.NATIVE.airway(terrain, start, goal, 1.0, LIMITS),
        )) {
            val route = assertIs<Outcome.Found<Route>>(search.advanceToEnd()).value
            assertTrue(route.canReach && route.end.distanceTo(start) >= 29.0, "ends at ${route.end}")
        }
    }

    /**
     * A flight through scattered blocks to a goal walled in on every side.
     */
    private fun lost(
        limits: Limits,
        fields: DistanceFields = DistanceFields(FieldChoice.CPU),
        sliceNanos: Long = SlicedSearch.SLICE_NANOS,
    ): FlightSearch<Route> {
        val random = Random(1)
        val world = TestWorld()
        for (x in 0..47) for (y in 0..47) for (z in 0..47) {
            if (random.nextInt(4) == 0) world.set(x, y, z, TestWorld.STONE)
        }
        world.fill(8, 8, 8, 8, 9, 8, AIR).fill(36, 16, 16, 44, 24, 24).fill(38, 18, 18, 42, 22, 22, AIR)
        val goal = NearDestination(feet(40, 20, 20), 1.0)
        return assertNotNull(
            createFlightSearch(
                Flyer.NATIVE.terrain(world), feet(8, 8, 8), goal, CREATIVE, limits, fields = fields,
                sliceNanos = sliceNanos,
            ),
        )
    }

    @Test
    fun `shows and stops a search between slices`() {
        val limits = Limits(64.0, visitedNodesPerSlice = 100, maxComputeNanos = Long.MAX_VALUE)
        val search = lost(limits, sliceNanos = 0)
        assertNull(search.preview())
        assertEquals(Outcome.Searching, search.advance())
        assertEquals(feet(8, 8, 8), assertNotNull(search.preview()).first())
        search.cancel()
        assertEquals(Outcome.Failed(Failure.NO_PATH), search.advance())
    }

    @Test
    fun `works for a slice of time, not of nodes`() {
        val limits = Limits(64.0, maxVisitedNodes = 20_000, visitedNodesPerSlice = 1, maxComputeNanos = Long.MAX_VALUE)
        val search = lost(limits, sliceNanos = Long.MAX_VALUE)
        assertNotEquals(Outcome.Searching, search.advance())
    }

    @Test
    fun `gives the way so far when its time is up`() {
        val search = lost(Limits(64.0, visitedNodesPerSlice = 100, maxComputeNanos = 0))
        assertTrue(!assertIs<Outcome.Found<Route>>(search.advance()).value.canReach)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `flies where a player of its size fits`() {
        val world = TestWorld().fill(20, 0, 0, 20, 40, 40).set(20, 20, 20, AIR)
        val limits = Limits(64.0, maxVisitedNodes = 20_000, maxComputeNanos = Long.MAX_VALUE)
        val isStraight = listOf(0.5f, 1f).map { scale ->
            val goal = NearDestination(feet(30, 20, 20), 1.0)
            val traits = MotionTraits(scale = scale)
            val search = createFlightSearch(
                Flyer.NATIVE.terrain(world), feet(10, 20, 20), goal, CREATIVE, limits, traits,
                DistanceFields(FieldChoice.CPU),
            )
            val route = (assertNotNull(search).advanceToEnd() as? Outcome.Found)?.value
            route != null && route.canReach && route.points.all { it.distanceTo(feet(20, 20, 20)) < 11.0 }
        }
        assertEquals(listOf(true, false), isStraight)
    }

    @Test
    fun `says which backend filled the field`() {
        val search = lost(LIMITS)
        assertNull(search.report)
        assertTrue(!assertIs<Outcome.Found<Route>>(search.advanceToEnd()).value.canReach)
        val report = assertNotNull(search.report)
        assertEquals(FieldBackend.CPU to FieldReason.ASKED, report.backend to report.reason)
    }

    @Test
    fun `finds the same way with the graphics card asked for`() {
        val (cpu, gpu) = lost(LIMITS) to lost(LIMITS, DistanceFields(FieldChoice.GPU, withSoftware = true))
        val (expected, points) = listOf(cpu, gpu).map { assertIs<Outcome.Found<Route>>(it.advanceToEnd()).value.points }
        assertEquals(expected, points)
        val (backend, reason) = assertNotNull(gpu.report)
        assertEquals(if (backend == FieldBackend.GPU) FieldReason.ASKED else FieldReason.MISSING, reason)
        println("The field came from the $backend")
    }
}
