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

package net.ccbluex.agent.pathfinder.records

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Path
import kotlin.test.Test

/**
 * Writes searches of the Kotlin route search for the Rust one to be measured against, into the folder the environment
 * variable `WALK_RECORDS` names.
 *
 * @agent claude-opus-5-6
 */
class RouteRecordsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val WARM_UPS = 3
    }

    private fun write(name: String, records: Records, warmUps: Int = 1, cases: () -> List<Case>) {
        val folder = System.getenv("WALK_RECORDS")
        assumeTrue(folder != null, "WALK_RECORDS names no folder")
        val searches = cases()
        repeat(warmUps) { searches.forEach { it.run() } }
        searches.forEach(records::add)
        records.write(Path.of(folder, name))
        println(records.summary)
    }

    @Test
    fun `the searches of the tests`() = write("tests.txt", Records(runs = 3)) {
        RoutingCases().all() + jumpCases() + stageCases()
    }

    @Test
    fun `small random places`() = write("random.txt", Records(runs = 3)) {
        RandomCases(seed = 1, width = 20).take(121)
    }

    @Test
    fun `more small random places`() = write("more.txt", Records(runs = 1)) {
        RandomCases(seed = 2, width = 20).take(605)
    }

    @Test
    fun `large places`() = write("bench.txt", Records(runs = 5, measuresLive = true), WARM_UPS, ::largeCases)
}
