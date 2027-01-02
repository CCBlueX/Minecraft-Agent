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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.Searcher
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.route.Search
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.LevelBlocks
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class NativeRunSearchTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val EFFORT = NativeEffort(ticks = 1_000_000, landings = 40)
        private val FINISH = NativeFinish.Inside(AABB(12.0, 1.0, 0.0, 13.0, 3.0, 1.0))
    }

    private val traits = MotionTraits.DEFAULT
    private val blocks by lazy {
        Searcher.NATIVE.terrain(TestWorld.flat().fill(5, 1, -30, 5, 2, 3)).level
    }

    private fun start(): NativePlayer = NativePlayer().apply {
        pos = Vec3(0.5, 1.0, 0.5)
        onGround = true
    }

    private fun search(
        finish: NativeFinish = FINISH,
        effort: NativeEffort = EFFORT,
        rules: NativeRules? = null,
        blocks: LevelBlocks = this.blocks,
        start: NativePlayer = start(),
        maxComputeNanos: Long = Long.MAX_VALUE,
        newKotlinSearch: () -> Search<NativeRun> = { error("the library can do it") },
    ): NativeRunSearch<NativeRun> = assertNotNull(
        nativeRun(blocks, traits, NativeCourse(start, finish), effort, rules, maxComputeNanos, newKotlinSearch) { it },
    )

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    @Test
    fun `finds a run the simulation repeats`() {
        val search = search()
        assertNull(search.best)
        assertNull(search.preview())
        val run = assertIs<Outcome.Found<NativeRun>>(search.advanceToEnd()).value
        assertTrue(search.ticks >= EFFORT.ticks)
        assertEquals(run.path.map { it.pos }, search.preview())
        val path = (blocks as NativeSnapshot).toNative().use { it.path(start(), traits, run.inputs) }
        assertEquals(run.path.map { it.pos }, path.map { it.pos })
        assertTrue(path.last().pos.x > 11.6, "${path.last().pos}")
    }

    @Test
    fun `starts where the player was`() {
        val start = start()
        val search = search(start = start)
        start.pos = Vec3(-9.5, 1.0, -9.5)
        val run = assertIs<Outcome.Found<NativeRun>>(search.advanceToEnd()).value
        assertTrue(run.path.first().pos.distanceTo(start().pos) < 0.5)
    }

    @Test
    fun `ends within the radius`() {
        val center = Vec3(-6.5, 1.0, 4.5)
        val outcome = search(NativeFinish.Near(center, radius = 0.5)).advanceToEnd()
        val run = assertIs<Outcome.Found<NativeRun>>(outcome).value
        assertTrue(run.path.last().pos.distanceTo(center) <= 0.5)
    }

    @Test
    fun `keeps out of an area`() {
        val closed = NativeArea(BlockPos(4, 0, -30), BlockPos(6, 4, 30), NativeBlockRule(canEnter = false))
        val rules = NativeRules((blocks as NativeSnapshot).registry, areas = listOf(closed))
        assertIs<Outcome.Failed>(search(rules = rules).advanceToEnd())
    }

    @Test
    fun `ends with the best run in time`() {
        val endless = NativeEffort(ticks = Long.MAX_VALUE, landings = 40)
        val search = search(effort = endless, maxComputeNanos = TimeUnit.SECONDS.toNanos(3))
        assertIs<Outcome.Found<NativeRun>>(search.advanceToEnd())
    }

    @Test
    fun `finds nothing once cancelled`() {
        val search = search()
        search.cancel()
        assertEquals(Outcome.Failed(Failure.NO_PATH), search.advanceToEnd())
    }

    @Test
    fun `goes on in Kotlin where the library refuses`() {
        val refused = object : LevelBlocks by blocks, NativeSnapshot by blocks as NativeSnapshot {
            override val registry: NativeRegistry get() = error("too many states")
        }
        val kotlin = object : Search<NativeRun> {
            override fun advance(): Outcome<NativeRun> = Outcome.AlreadyThere
        }
        assertEquals(Outcome.AlreadyThere, search(blocks = refused, newKotlinSearch = { kotlin }).advanceToEnd())
    }
}
