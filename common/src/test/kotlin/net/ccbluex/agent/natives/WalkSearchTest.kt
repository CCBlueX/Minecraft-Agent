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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.Searcher
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.records.Case
import net.ccbluex.agent.pathfinder.records.RandomCases
import net.ccbluex.agent.pathfinder.records.RoutingCases
import net.ccbluex.agent.pathfinder.records.jumpCases
import net.ccbluex.agent.pathfinder.records.stageCases
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.BoxDestination
import net.ccbluex.agent.pathfinder.route.Destination
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.io.path.Path
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class WalkSearchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val ROUNDING = 1e-6
    }

    private val walled = TestWorld.flat().fill(5, 1, -30, 5, 2, 30)

    private fun search(limits: Limits, sliceNanos: Long = 0): Search<Route> = assertNotNull(
        createWalkSearch(
            Searcher.NATIVE.terrain(walled), feet(0, 1, 0), BlockDestination(listOf(BlockPos(10, 1, 0))),
            walkAbilities(), limits, sliceNanos,
        ),
    )

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    @Test
    fun `finds what Kotlin finds at no higher cost`() {
        val cases = RoutingCases().all() + jumpCases() + stageCases() + RandomCases(seed = 1, width = 20).take(121)
        val worse = cases.mapNotNull { case -> difference(case)?.let { "${case.name}: $it" } }
        assertEquals(emptyList(), worse, "of ${cases.size} searches")
    }

    private fun difference(case: Case): String? {
        val kotlin = case.run().outcome
        val terrain = Terrain(case.scene.snapshot(), canOpenDoors = case.walker.opensDoors)
        val limits = Limits(64.0, maxVisitedNodes = case.maxVisitedNodes, maxComputeNanos = Long.MAX_VALUE)
        val goal = case.goal.destination(case.start, terrain)
        val native = Searcher.NATIVE.search(terrain, case.start, goal, case.walker.abilities, limits).advanceToEnd()
        val (expected, actual) = (kotlin as? Outcome.Found)?.value to (native as? Outcome.Found)?.value
        return when {
            expected == null && actual == null -> if (kotlin == native) null else "$native instead of $kotlin"
            expected == null || actual == null -> "$native instead of $kotlin"
            expected.canReach != actual.canReach -> "reaches the goal: ${actual.canReach}"
            expected.canReach && actual.cost > expected.cost + ROUNDING -> "${actual.cost} instead of ${expected.cost}"
            else -> null
        }
    }

    @Test
    fun `shows how far it got between slices`() {
        val search = search(Limits(64.0, visitedNodesPerSlice = 50))
        assertNull(search.preview())
        assertEquals(Outcome.Searching, search.advance())
        assertEquals(feet(0, 1, 0), assertNotNull(search.preview()).first())
        assertTrue(assertIs<Outcome.Found<Route>>(search.advanceToEnd()).value.canReach)
    }

    @Test
    fun `goes on for the time of a slice`() {
        val limits = Limits(64.0, maxComputeNanos = Long.MAX_VALUE, visitedNodesPerSlice = 1)
        val search = search(limits, sliceNanos = Long.MAX_VALUE)
        assertTrue(assertIs<Outcome.Found<Route>>(search.advance()).value.canReach)
    }

    @Test
    fun `gives the way so far when its time is up`() {
        val route = assertIs<Outcome.Found<Route>>(
            search(Limits(64.0, maxComputeNanos = 0, visitedNodesPerSlice = 50)).advance(),
        ).value
        assertTrue(!route.canReach && route.steps.isNotEmpty())
    }

    @Test
    fun `stops when cancelled`() {
        val search = search(Limits(64.0, visitedNodesPerSlice = 50))
        assertEquals(Outcome.Searching, search.advance())
        search.cancel()
        assertEquals(Outcome.Failed(Failure.NO_PATH), search.advance())
    }

    /**
     * @agent claude-opus-5-6
     */
    @ParameterizedTest
    @ValueSource(floats = [0.5f, 1f, 1.5f])
    fun `touches a box with the size of the player`(scale: Float) {
        val (width, height) = 0.6 * scale to 1.8 * scale
        val box = AABB(10.3, 3.0, -3.8, 10.7, 3.5, -3.2)
        val goal = BoxDestination(box, width, height)
        val standing = walkAbilities().withMotion(MotionTraits(scale = scale))
        val world = TestWorld.flat().fill(9, 1, -5, 11, 1, -3)
        val search = createWalkSearch(Searcher.NATIVE.terrain(world), feet(0, 1, 0), goal, standing, Limits(64.0))
        val route = assertIs<Outcome.Found<Route>>(assertNotNull(search).advanceToEnd()).value
        val end = route.steps.last().feet
        val body = AABB(
            end.x - width / 2, end.y, end.z - width / 2, end.x + width / 2, end.y + height, end.z + width / 2,
        )
        assertEquals(body.intersects(box), route.canReach, "ends at $end")
        assertEquals(scale >= 1f, route.canReach)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `leaves a box no block touches to Kotlin`() {
        val goal = BoxDestination(AABB(0.95, 1.0, 0.95, 1.05, 1.1, 1.05), width = 0.2)
        val terrain = Searcher.NATIVE.terrain(walled)
        assertNull(createWalkSearch(terrain, feet(0, 1, 0), goal, walkAbilities(), Limits(64.0)))
    }

    @Test
    fun `leaves to Kotlin what it cannot know`() {
        val goal = BlockDestination(listOf(BlockPos(10, 1, 0)))
        val limits = Limits(64.0)
        assertNull(createWalkSearch(walled.terrain(), feet(0, 1, 0), goal, walkAbilities(), limits))

        val own = object : Destination by goal {}
        val terrain = Searcher.NATIVE.terrain(walled)
        assertNull(createWalkSearch(terrain, feet(0, 1, 0), own, walkAbilities(), limits))
    }
}
