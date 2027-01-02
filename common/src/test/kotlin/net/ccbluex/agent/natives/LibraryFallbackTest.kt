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

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.feet
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.completePath
import net.ccbluex.agent.pathfinder.flight.FlyAbilities
import net.ccbluex.agent.pathfinder.glide.GlideAbilities
import net.ccbluex.agent.pathfinder.level.LevelSnapshot
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.NearDestination
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.v26_4_1.GameBlocks
import net.ccbluex.agent.world.LevelBlocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.lang.foreign.Arena
import java.lang.foreign.ValueLayout.JAVA_INT
import kotlin.io.path.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What the library cannot do, or is handed wrong, never costs a route.
 *
 * @agent claude-opus-5-6
 */
class LibraryFallbackTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val CELLS_AT = 28L
        private val LIMITS = Limits(64.0, maxComputeNanos = Long.MAX_VALUE)
    }

    private val walled = TestWorld.flat().fill(5, 1, -30, 5, 2, 30)
    private val start = feet(0, 1, 0)
    private val goal = BlockDestination(listOf(BlockPos(10, 1, 0)))

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    private class Refused(snapshot: LevelSnapshot, private val failure: Throwable) :
        LevelBlocks by snapshot, GameBlocks by snapshot, SharedSnapshot by snapshot {
        override val registry: BlockRegistry get() = throw failure
    }

    private fun search(level: LevelBlocks, abilities: WalkAbilities = walkAbilities()): Search<Route> =
        assertNotNull(createWalkSearch(Terrain(level), start, goal, abilities, LIMITS))

    @Test
    fun `a search the library refuses goes on in Kotlin`() {
        for (failure in listOf(IllegalStateException("too many"), NoClassDefFoundError("LevelSections"))) {
            val search = search(Refused(walled.snapshot(), failure))
            completePath(search.advanceToEnd())
            search.preview()
            search.cancel()
        }
    }

    private fun flights(blocks: LevelBlocks): List<Search<*>> {
        val terrain = Terrain(blocks)
        val near = NearDestination(Vec3(40.5, 1.0, 0.5), 1.0)
        val (high, glider) = feet(0, 41, 0) to GlideAbilities(rockets = 0, rocketTicks = 0, glideTicks = 2_400)
        val limits = Limits(64.0)
        return listOfNotNull(
            createFlightSearch(terrain, start, goal, FlyAbilities.creative(0.05f, isFlying = true), limits),
            createAirwaySearch(terrain, high, near, clearance = 1.0, limits),
            createGlideSearch(terrain, high, near.center, near.radius, glider),
        ).also { assertEquals(3, it.size) }
    }

    @Test
    fun `flights the library refuses go on in Kotlin`() {
        for (failure in listOf(IllegalStateException("too many"), NoClassDefFoundError("LevelSections"))) {
            val ways = flights(Refused(walled.snapshot(), failure)).zip(flights(walled.snapshot()))
            for ((refused, native) in ways) {
                assertTrue(refused.readsAhead)
                assertIs<Outcome.Found<*>>(refused.advanceToEnd())
                assertIs<Outcome.Found<*>>(native.advanceToEnd())
                assertEquals(listOf(false, true), listOf(refused.readsAhead, native.readsAhead))
                refused.preview()
                refused.cancel()
            }
        }
    }

    @Test
    fun `flights that are cancelled first find nothing`() {
        for (search in flights(walled.snapshot())) {
            search.cancel()
            assertIs<Outcome.Failed>(search.advanceToEnd())
        }
    }

    @Test
    fun `a game without a registry is not asked again`() {
        var tries = 0
        val registries = BlockRegistries {
            tries++
            error("too many states")
        }
        repeat(3) { assertFailsWith<IllegalStateException> { registries.registry("some tags") } }
        assertEquals(1, tries)
        assertFailsWith<IllegalStateException> { registries.registry("other tags") }
        assertEquals(2, tries)
    }

    @Test
    fun `more shapes than the library can number are refused`() {
        val state = (walled.snapshot() as SharedSnapshot).stateById(0)
        val states = List(1 shl 16) { index ->
            val shape = BlockShape(doubleArrayOf(0.0, 0.0, 0.0, 1.0, (index + 1.0) / (1 shl 17), 1.0))
            BlockStateEntry(
                block = 0, toggled = index, collisionShape = shape,
                outlineShape = BlockShape(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, (index + 1.0) / (1 shl 17))),
                flags = emptySet(), fluid = state.fluidState, sturdyFaces = emptySet(), facing = null,
                destroySpeed = 1f,
            )
        }
        val block = BlockEntry(emptySet(), emptySet(), 0.6f, 1f, 1f, 0f, 0f, "stone")
        assertFailsWith<IllegalArgumentException> {
            BlockRegistry(MovementRules.V26_4_1, listOf(block), states, emptyList())
        }
    }

    @Test
    fun `break ticks are worked out only for blocks that are there`() {
        val asked = HashSet<String>()
        val abilities = walkAbilities(canBreak = true)
        val counted = WalkAbilities(
            canBreak = true, canPlace = false, placeableBlocks = 0, canParkour = false, canSprint = true, safeFall = 3,
            waterFall = 20, breakTicks = { state -> 10.0.also { asked += state.toString() } }, avoid = abilities.avoid,
        )
        assertTrue(completePath(search(walled.snapshot(), counted).advanceToEnd()).steps.any { it.breaks.isNotEmpty() })
        assertTrue(asked.size in 1..2, "$asked")
    }

    @Test
    fun `cells that change meanwhile are counted as they are copied`() {
        val growing = object : LongOpenHashSet() {
            override fun toLongArray(): LongArray = super.toLongArray().also { add(size.toLong()) }

            override val size: Int get() = super.size.also { if (it < 100) add(it.toLong()) }
        }
        Arena.ofConfined().use { arena ->
            val walk = walkAbilities(avoid = growing)
            val abilities = AbilitiesBuffer(arena, walk, canOpenDoors = false, walled.snapshot().breakTicks(walk))
            val counts = (0 until 3).map { abilities.numbers.get(JAVA_INT, CELLS_AT + it * Int.SIZE_BYTES) }
            assertEquals(abilities.cells.byteSize(), counts.sum() * BLOCK_POS)
        }
    }
}
