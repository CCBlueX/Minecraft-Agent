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
import net.ccbluex.agent.pathfinder.route.Failure
import net.ccbluex.agent.pathfinder.route.Outcome
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.test.assertEquals
import kotlin.test.assertIs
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

        private val EFFORT = NativeEffort(ticks = 1_000_000, landings = 40, maxLandings = 10_000)
        private val FINISH = NativeFinish.Inside(AABB(12.0, 1.0, 0.0, 13.0, 3.0, 1.0))
    }

    private val traits = NativeTraits()
    private val blocks by lazy {
        Searcher.NATIVE.terrain(TestWorld.flat().fill(5, 1, -30, 5, 2, 3)).level as NativeSnapshot
    }

    private fun search(finish: NativeFinish = FINISH, rules: NativeRules = blocks.registry.rules): NativeRunSearch {
        val start = NativePlayer()
        start.pos = Vec3(0.5, 1.0, 0.5)
        start.onGround = true
        return blocks.toNative().use { NativeRunSearch(it, rules, traits, NativeCourse(start, finish)) }
    }

    @BeforeEach
    fun `needs the library`() {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    @Test
    fun `finds a run the simulation repeats`() {
        val search = search()
        assertNull(search.best())
        val run = assertIs<Outcome.Found<NativeRun>>(search.search(EFFORT)).value
        assertTrue(search.ticks >= EFFORT.ticks)
        val player = NativePlayer()
        player.pos = Vec3(0.5, 1.0, 0.5)
        player.onGround = true
        val path = blocks.toNative().use { it.path(player, traits, run.inputs) }
        assertEquals(run.path.map { it.pos }, path.map { it.pos })
        assertTrue(path.last().pos.x > 11.6, "${path.last().pos}")
        assertEquals(run, run.copy(time = run.time))
    }

    @Test
    fun `ends within the radius`() {
        val center = Vec3(-6.5, 1.0, 4.5)
        val run = assertIs<Outcome.Found<NativeRun>>(search(NativeFinish.Near(center, radius = 0.5)).search(EFFORT))
        assertTrue(run.value.path.last().pos.distanceTo(center) <= 0.5)
    }

    @Test
    fun `keeps out of an area`() {
        val closed = NativeArea(BlockPos(4, 0, -30), BlockPos(6, 4, 30), NativeBlockRule(canEnter = false))
        val rules = NativeRules(blocks.registry, areas = listOf(closed))
        assertIs<Outcome.Failed>(search(rules = rules).search(EFFORT))
    }

    @Test
    fun `stops when cancelled`() {
        val search = search()
        search.cancel()
        assertEquals(Outcome.Failed(Failure.NO_PATH), search.search(EFFORT))
    }
}
